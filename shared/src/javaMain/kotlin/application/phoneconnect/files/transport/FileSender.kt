package application.phoneconnect.files.transport

import application.phoneconnect.files.FileDetails
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferRequest
import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.InputStream
import java.util.UUID

internal class FileSender(
    private val session: Files,
) {
    fun sendBatch(files: List<SelectedFile>): Job? {
        val batch = reserveBatch(files) ?: return null
        return session.host.scope.launch {
            try {
                var index = 0
                var proceed = true
                while (index < files.size && proceed) {
                    val file = files[index]
                    val sending = sendOne(file.name, file.size, file.open, batch, index == 0)
                    sending?.join()
                    proceed =
                        sending != null && batch.accepted.await() && !synchronized(session.lock) { session.closed }
                    index++
                }
            } finally {
                runCatching { session.frame("FILE_BATCH_END", batch.id) }
                synchronized(session.lock) { if (session.outgoingBatch === batch) session.outgoingBatch = null }
            }
        }
    }

    fun sendOne(
        name: String,
        size: Long,
        open: () -> InputStream,
        batch: FileBatchDelivery? = null,
        firstInBatch: Boolean = false,
    ): Job? {
        val delivery = reserveDelivery(name, size, batch, firstInBatch) ?: return null
        delivery.progress.status(TransferStatus.Queued)
        return session.host.scope.launch { deliver(delivery, name, size, open, batch, firstInBatch) }
    }

    private suspend fun deliver(
        delivery: FileDelivery,
        name: String,
        size: Long,
        open: () -> InputStream,
        batch: FileBatchDelivery?,
        firstInBatch: Boolean,
    ) {
        var declined = false
        try {
            val accepted = requestDownload(delivery, name, size, batch, firstInBatch)
            if (!accepted) {
                delivery.decline()
                declined = true
                session.host.report("Download declined or expired for $name.")
            } else {
                delivery.beginTransfer()
                sendContents(delivery, name, size, open)
                confirmSaved(delivery, name)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            delivery.failed()
            if (delivery.stage.get() == TransferStatus.Failed) session.host.report("Couldn't send $name.")
        } finally {
            finishDelivery(delivery, name, batch, firstInBatch, declined)
        }
    }

    private fun finishDelivery(
        delivery: FileDelivery,
        name: String,
        batch: FileBatchDelivery?,
        firstInBatch: Boolean,
        declined: Boolean,
    ) {
        val unfinished =
            delivery.stage.get().let {
                it == TransferStatus.Queued || it == TransferStatus.InProgress || it == TransferStatus.Saving
            }
        if (unfinished && !synchronized(session.lock) { session.closed }) {
            delivery.stage.set(TransferStatus.Cancelled)
            delivery.progress.status(TransferStatus.Cancelled, "Transfer cancelled")
        }

        if (firstInBatch) batch?.accepted?.complete(false)
        delivery.source = null
        if (delivery.stage.get() != TransferStatus.Completed) {
            runCatching { session.frame("FILE_CANCEL", delivery.id) }
        }
        synchronized(session.lock) { if (session.outgoing === delivery) session.outgoing = null }
        if (delivery.stage.get() == TransferStatus.Cancelled && !declined) session.host.report("Cancelled $name.")
    }

    suspend fun requestDownload(
        delivery: FileDelivery,
        name: String,
        size: Long,
        batch: FileBatchDelivery?,
        firstInBatch: Boolean,
    ): Boolean {
        session.host.report("Waiting for approval to send $name.")
        val manifest = batch?.files?.takeIf { firstInBatch }
        session.frame(if (manifest == null) "FILE_OFFER" else "FILE_BATCH_OFFER", delivery.id, delivery = delivery) {
            if (manifest == null) {
                writeUTF(name)
                writeLong(size)
            } else {
                writeInt(manifest.size)
                manifest.forEach {
                    writeUTF(it.name)
                    writeLong(it.size)
                }
            }
        }
        val accepted = withTimeoutOrNull(65_000) { delivery.accepted.await() } ?: false
        if (firstInBatch) batch?.accepted?.complete(accepted)
        return accepted
    }

    fun sendContents(
        delivery: FileDelivery,
        name: String,
        size: Long,
        open: () -> InputStream,
    ) {
        DataInputStream(open()).use { source ->
            delivery.source = source
            if (delivery.stage.get() == TransferStatus.Cancelled) throw FileTransferCancelled()
            delivery.progress.status(TransferStatus.InProgress)
            session.host.report("Sending $name…")
            val buffer = ByteArray(CHUNK)
            var remaining = size
            var bufferedBytes = 0
            var flushedAt = System.nanoTime()
            while (remaining > 0) {
                if (delivery.stage.get() == TransferStatus.Cancelled) throw FileTransferCancelled()
                val count = minOf(remaining, CHUNK.toLong()).toInt()
                source.readFully(buffer, 0, count)
                bufferedBytes += count
                val now = System.nanoTime()
                val flush = bufferedBytes >= FLUSH_BYTES || now - flushedAt >= FLUSH_NANOS
                session.frame("FILE_DATA", delivery.id, flush, delivery) {
                    writeInt(count)
                    write(buffer, 0, count)
                }
                remaining -= count
                delivery.progress.transferred(size - remaining)
                if (flush) {
                    bufferedBytes = 0
                    flushedAt = System.nanoTime()
                }
            }
            check(source.read() == -1) { "File size changed" }
        }
        delivery.source = null
    }

    suspend fun confirmSaved(
        delivery: FileDelivery,
        name: String,
    ) {
        if (!delivery.stage.compareAndSet(
                TransferStatus.InProgress,
                TransferStatus.Saving,
            )
        ) {
            throw FileTransferCancelled()
        }
        session.frame("FILE_END", delivery.id, delivery = delivery)
        delivery.progress.status(TransferStatus.Saving)
        val saved = delivery.saved.await()
        if (delivery.stage.get() == TransferStatus.Cancelled ||
            (saved && !delivery.stage.compareAndSet(TransferStatus.Saving, TransferStatus.Completed))
        ) {
            throw FileTransferCancelled()
        }
        if (saved) {
            delivery.progress.status(TransferStatus.Completed)
            session.host.report("Sent $name.")
        } else {
            delivery.stage.set(TransferStatus.Failed)
            delivery.progress.status(
                TransferStatus.Failed,
                "The receiving device could not save the file",
            )
            session.host.report("The receiving device could not save $name.")
        }
    }

    fun closeSource(delivery: FileDelivery) {
        session.host.scope.launch { runCatching { delivery.source?.close() } }
    }

    private fun reserveBatch(files: List<SelectedFile>): FileBatchDelivery? {
        if (!session.batchEnabled) {
            session.host.report("Update Phone Connect on both devices to download multiple files with one approval.")
            return null
        }
        val details = files.map { FileDetails(it.name, it.size) }
        return if (!validBatch(details)) {
            session.host.report("Choose 2–1000 files with valid names and known sizes.")
            null
        } else {
            synchronized(session.lock) {
                when {
                    session.closed -> {
                        null
                    }

                    session.outgoing != null || session.outgoingBatch != null -> {
                        session.host.report("Files are already being sent to this device.")
                        null
                    }

                    else -> {
                        FileBatchDelivery(details).also { session.outgoingBatch = it }
                    }
                }
            }
        }
    }

    private fun reserveDelivery(
        name: String,
        size: Long,
        batch: FileBatchDelivery?,
        first: Boolean,
    ): FileDelivery? {
        if (!validName(name) || size < 0) {
            session.host.report("Choose a file with a valid name and a known size.")
            return null
        }
        return synchronized(session.lock) {
            when {
                session.closed -> {
                    null
                }

                session.outgoing != null || session.outgoingBatch !== batch -> {
                    session.host.report("A file is already being sent to this device.")
                    null
                }

                else -> {
                    val id = if (first) checkNotNull(batch).id else UUID.randomUUID().toString()
                    val progress =
                        TransferProgressTracker(
                            TransferProgress(TransferRequest(id, session.peer.id, name, size), peer = session.peer),
                            session.host.scope,
                            session.host.progress,
                        )
                    FileDelivery(id, progress).also { session.outgoing = it }
                }
            }
        }
    }
}
