package application.phoneconnect.files.transport

import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.FileDetails
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.files.TransferDirection
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferRequest
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.model.DeviceIdentity
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val CHUNK = 64 * 1024
private const val FLUSH_BYTES = 512 * 1024
private const val FLUSH_NANOS = 25_000_000L

private class TransferCancelled : Exception()

internal class Files(
    val socket: Socket,
    private val output: DataOutputStream,
    private val directory: File,
    private val scope: CoroutineScope,
    private val publish: (File, String) -> String,
    private val prompt: (IncomingFile, Boolean) -> Unit,
    private val report: (String) -> Unit,
    private val localId: String,
    private val peer: DeviceIdentity,
    private val onProgress: (TransferProgress) -> Unit,
    private val batchEnabled: Boolean = false,
) {
    private class BatchDelivery(val files: List<FileDetails>) {
        val id: String = UUID.randomUUID().toString()
        val accepted = CompletableDeferred<Boolean>()
    }

    private class Receipt(
        val offer: IncomingFile, val wireId: String, val progress: ProgressTracker
    ) {
        var temporary: File? = null
        var stream: OutputStream? = null
        var buffer: ByteArray? = null
        var remaining = offer.size
        var timeout: Job? = null
        var cancelled = false
    }

    private class Delivery(val id: String, val progress: ProgressTracker) {
        val accepted = CompletableDeferred<Boolean>()
        val saved = CompletableDeferred<Boolean>()
        val stage = AtomicReference(TransferStatus.Queued)

        @Volatile
        var source: InputStream? = null

        fun cancel(remote: Boolean): Boolean {
            var previous: TransferStatus
            do {
                previous = stage.get()
                if (previous != TransferStatus.Queued && previous != TransferStatus.InProgress && !(remote && previous == TransferStatus.Saving)) return false
            } while (!stage.compareAndSet(previous, TransferStatus.Cancelled))
            progress.status(
                TransferStatus.Cancelled,
                if (remote) "Cancelled by the receiving device" else "Transfer cancelled"
            )
            accepted.complete(false)
            saved.complete(false)
            return true
        }
    }

    /** Publish at most four progress samples per second, including zero speed during a stall. */
    private class ProgressTracker(
        initial: TransferProgress,
        private val scope: CoroutineScope,
        private val publish: (TransferProgress) -> Unit,
    ) {
        private var snapshot = initial
        private var bytes = 0L
        private var sampledBytes = 0L
        private var sampledAt = 0L
        private var sampler: Job? = null

        @Synchronized
        fun transferred(total: Long) {
            bytes = total
        }

        @Synchronized
        fun status(status: TransferStatus, error: String? = null) {
            if (!snapshot.isActive) return
            sampler?.cancel()
            sampler = null
            snapshot = snapshot.copy(
                bytesTransferred = bytes, status = status, error = error, bytesPerSecond = 0
            )
            publish(snapshot)
            if (status == TransferStatus.InProgress) {
                sampledBytes = bytes
                sampledAt = System.nanoTime()
                sampler = scope.launch {
                    while (true) {
                        delay(250)
                        sample()
                    }
                }
            }
        }

        @Synchronized
        private fun sample() {
            if (snapshot.status != TransferStatus.InProgress) return
            val now = System.nanoTime()
            val elapsed = (now - sampledAt).coerceAtLeast(1)
            val speed = ((bytes - sampledBytes).toDouble() * 1_000_000_000 / elapsed).toLong()
            sampledBytes = bytes
            sampledAt = now
            snapshot = snapshot.copy(bytesTransferred = bytes, bytesPerSecond = speed)
            publish(snapshot)
        }
    }

    private val lock = Any()
    private var incoming: Receipt? = null
    private var outgoing: Delivery? = null
    private var outgoingBatch: BatchDelivery? = null
    private var approvedBatchId: String? = null
    private val approvedFiles = ArrayDeque<FileDetails>()
    private var closed = false

    fun send(name: String, size: Long, open: () -> InputStream): Job? = sendOne(name, size, open)

    fun sendBatch(files: List<SelectedFile>): Job? {
        if (!batchEnabled) {
            report("Update Phone Connect on both devices to download multiple files with one approval.")
            return null
        }
        val details = files.map { FileDetails(it.name, it.size) }
        if (!validBatch(details)) {
            report("Choose 2–1000 files with valid names and known sizes.")
            return null
        }
        val batch = synchronized(lock) {
            if (closed) return null
            if (outgoing != null || outgoingBatch != null) {
                report("Files are already being sent to this device.")
                return null
            }
            BatchDelivery(details).also { outgoingBatch = it }
        }
        return scope.launch {
            try {
                for ((index, file) in files.withIndex()) {
                    val sending = sendOne(file.name, file.size, file.open, batch, index == 0) ?: break
                    sending.join()
                    if (!batch.accepted.await() || synchronized(lock) { closed }) break
                }
            } finally {
                runCatching { frame("FILE_BATCH_END", batch.id) }
                synchronized(lock) { if (outgoingBatch === batch) outgoingBatch = null }
            }
        }
    }

    private fun sendOne(
        name: String,
        size: Long,
        open: () -> InputStream,
        batch: BatchDelivery? = null,
        firstInBatch: Boolean = false,
    ): Job? {
        if (!validName(name) || size < 0) {
            report("Choose a file with a valid name and a known size.")
            return null
        }
        val delivery = synchronized(lock) {
            if (closed) return null
            if (outgoing != null || outgoingBatch !== batch) {
                report("A file is already being sent to this device.")
                return null
            }
            val id = if (firstInBatch) checkNotNull(batch).id else UUID.randomUUID().toString()
            val progress = ProgressTracker(
                TransferProgress(TransferRequest(id, peer.id, name, size), peer = peer),
                scope,
                onProgress
            )
            Delivery(id, progress).also { outgoing = it }
        }
        delivery.progress.status(TransferStatus.Queued)
        return scope.launch {
            var declined = false
            try {
                report("Waiting for approval to send ${name}.")
                val manifest = batch?.files?.takeIf { firstInBatch }
                frame(if (manifest == null) "FILE_OFFER" else "FILE_BATCH_OFFER", delivery.id, delivery = delivery) {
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
                if (!accepted) {
                    if (delivery.stage.get() == TransferStatus.Cancelled) throw TransferCancelled()
                    delivery.stage.set(TransferStatus.Cancelled)
                    declined = true
                    delivery.progress.status(
                        TransferStatus.Cancelled, "Download declined or expired"
                    )
                    report("Download declined or expired for ${name}.")
                    return@launch
                }
                if (!delivery.stage.compareAndSet(
                        TransferStatus.Queued, TransferStatus.InProgress
                    )
                ) {
                    throw TransferCancelled()
                }
                open().use { source ->
                    delivery.source = source
                    if (delivery.stage.get() == TransferStatus.Cancelled) throw TransferCancelled()
                    delivery.progress.status(TransferStatus.InProgress)
                    report("Sending ${name}…")
                    val buffer = ByteArray(CHUNK)
                    val input = DataInputStream(source)
                    var remaining = size
                    var bufferedBytes = 0
                    var flushedAt = System.nanoTime()
                    while (remaining > 0) {
                        if (delivery.stage.get() == TransferStatus.Cancelled) throw TransferCancelled()
                        val count = minOf(remaining, CHUNK.toLong()).toInt()
                        input.readFully(buffer, 0, count)
                        bufferedBytes += count
                        val now = System.nanoTime()
                        val flush = bufferedBytes >= FLUSH_BYTES || now - flushedAt >= FLUSH_NANOS
                        frame("FILE_DATA", delivery.id, flush, delivery) {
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
                if (!delivery.stage.compareAndSet(
                        TransferStatus.InProgress, TransferStatus.Saving
                    )
                ) {
                    throw TransferCancelled()
                }
                frame("FILE_END", delivery.id, delivery = delivery)
                delivery.progress.status(TransferStatus.Saving)
                if (delivery.saved.await()) {
                    if (delivery.stage.compareAndSet(
                            TransferStatus.Saving, TransferStatus.Completed
                        )
                    ) {
                        delivery.progress.status(TransferStatus.Completed)
                        report("Sent ${name}.")
                    } else throw TransferCancelled()
                } else {
                    if (delivery.stage.get() == TransferStatus.Cancelled) throw TransferCancelled()
                    delivery.stage.set(TransferStatus.Failed)
                    delivery.progress.status(
                        TransferStatus.Failed, "The receiving device could not save the file"
                    )
                    report("The receiving device could not save ${name}.")
                }
            } catch (cancelled: CancellationException) {
                if (!synchronized(lock) { closed }) {
                    delivery.stage.set(TransferStatus.Cancelled)
                    delivery.progress.status(TransferStatus.Cancelled, "Transfer cancelled")
                }
                throw cancelled
            } catch (_: Exception) {
                if (delivery.stage.get() == TransferStatus.Cancelled) {
                    delivery.progress.status(TransferStatus.Cancelled, "Transfer cancelled")
                } else {
                    delivery.stage.set(TransferStatus.Failed)
                    delivery.progress.status(TransferStatus.Failed, "Transfer interrupted")
                    report("Couldn't send ${name}.")
                }
            } finally {
                if (firstInBatch) batch?.accepted?.complete(false)
                delivery.source = null
                if (delivery.stage.get() != TransferStatus.Completed) {
                    runCatching { frame("FILE_CANCEL", delivery.id) }
                }
                synchronized(lock) { if (outgoing === delivery) outgoing = null }
                if (delivery.stage.get() == TransferStatus.Cancelled && !declined) report("Cancelled ${name}.")
            }
        }
    }

    fun handle(command: String, input: DataInputStream, sender: DeviceIdentity): Boolean {
        if (command !in COMMANDS) return false
        val id = input.readUTF()
        require(id.length == 36)
        when (command) {
            "FILE_OFFER" -> offer(id, input.readUTF(), input.readLong(), sender)
            "FILE_BATCH_OFFER" -> {
                require(batchEnabled)
                val count = input.readInt()
                require(count in 2..1000)
                val files = List(count) {
                    val name = input.readUTF()
                    require(validName(name))
                    val size = input.readLong()
                    require(size >= 0)
                    FileDetails(name, size)
                }
                require(validBatch(files))
                offer(id, files.first().name, files.first().size, sender, files)
            }
            "FILE_BATCH_END" -> {
                require(batchEnabled)
                synchronized(lock) {
                    if (approvedBatchId == id) {
                        approvedFiles.clear()
                        approvedBatchId = null
                    }
                }
            }
            "FILE_DATA" -> receiveData(id, input)
            "FILE_END" -> finish(id)
            "FILE_CANCEL" -> {
                val delivery = synchronized(lock) {
                    incoming?.takeIf { it.wireId == id }?.let {
                        discard(it, TransferStatus.Cancelled, "The sender cancelled the transfer")
                    }
                    outgoing?.takeIf { it.id == id }
                }
                if (delivery?.cancel(remote = true) == true) closeSource(delivery)
            }

            "FILE_ACCEPT", "FILE_DECLINE" -> synchronized(lock) {
                outgoing?.takeIf { it.id == id }?.accepted?.complete(command == "FILE_ACCEPT")
            }

            "FILE_SAVED", "FILE_FAILED" -> synchronized(lock) {
                outgoing?.takeIf { it.id == id }?.saved?.complete(command == "FILE_SAVED")
            }
        }
        return true
    }

    private fun receiveData(id: String, input: DataInputStream) {
        val count = input.readInt()
        val receipt = synchronized(lock) {
            val active = checkNotNull(incoming?.takeIf { it.wireId == id && it.buffer != null })
            require(count in 1..CHUNK && count <= active.remaining)
            active
        }
        val chunk = checkNotNull(receipt.buffer)
        input.readFully(chunk, 0, count)
        synchronized(lock) {
            if (incoming !== receipt) return
            receipt.remaining -= count
            if (!receipt.cancelled) {
                receipt.stream!!.write(chunk, 0, count)
                receipt.progress.transferred(receipt.offer.size - receipt.remaining)
            }
        }
    }

    fun cancel(id: String) {
        val delivery = synchronized(lock) { outgoing?.takeIf { it.id == id } }
        if (delivery != null) {
            if (delivery.cancel(remote = false)) closeSource(delivery)
            return
        }
        val (wireId, command) = synchronized(lock) {
            val receipt = incoming?.takeIf { it.offer.id == id && !it.cancelled } ?: return
            if (receipt.stream == null) {
                discard(receipt, TransferStatus.Cancelled, "Transfer cancelled")
                receipt.wireId to "FILE_DECLINE"
            } else {
                receipt.cancelled = true
                receipt.progress.status(TransferStatus.Cancelled, "Transfer cancelled")
                runCatching { receipt.stream?.close() }
                receipt.stream = null
                receipt.temporary?.delete()
                receipt.wireId to "FILE_CANCEL"
            }
        }
        // Keep reading data already in flight until the sender acknowledges cancellation.
        runCatching { frame(command, wireId) }
    }

    private fun closeSource(delivery: Delivery) {
        scope.launch { runCatching { delivery.source?.close() } }
    }

    private fun offer(
        id: String,
        name: String,
        size: Long,
        sender: DeviceIdentity,
        files: List<FileDetails> = emptyList(),
    ) {
        var autoApproveId: String? = null
        val accepted = synchronized(lock) {
            if (closed || incoming != null || !validName(name) || size < 0 ||
                (files.isNotEmpty() && approvedBatchId != null)
            ) {
                false
            } else {
                val autoApprove = files.isEmpty() && approvedFiles.firstOrNull() == FileDetails(name, size)
                if (autoApprove) {
                    approvedFiles.removeFirst()
                } else {
                    approvedFiles.clear()
                    approvedBatchId = null
                }
                val offer = IncomingFile(UUID.randomUUID().toString(), sender, name, size, files)
                val progress = ProgressTracker(
                    TransferProgress(
                        TransferRequest(offer.id, localId, name, size),
                        direction = TransferDirection.Receiving,
                        peer = sender
                    ), scope, onProgress
                )
                val receipt = Receipt(offer, id, progress)
                incoming = receipt
                progress.status(TransferStatus.Queued)
                if (autoApprove) autoApproveId = offer.id else prompt(receipt.offer, true)
                receipt.timeout = scope.launch {
                    delay(60_000)
                    decide(receipt.offer.id, false)
                }
                true
            }
        }
        if (!accepted) frame("FILE_DECLINE", id)
        autoApproveId?.let { decide(it, true) }
    }

    fun decide(id: String, approve: Boolean) {
        val (receipt, command) = synchronized(lock) {
            val receipt =
                incoming?.takeIf { it.offer.id == id && it.stream == null && !it.cancelled }
                    ?: return
            receipt.timeout?.cancel()
            prompt(receipt.offer, false)
            if (!approve) {
                discard(receipt, TransferStatus.Cancelled, "Download declined or expired")
                return@synchronized receipt to "FILE_DECLINE"
            }
            try {
                receipt.temporary = File.createTempFile("incoming-", ".part", directory)
                receipt.stream = receipt.temporary!!.outputStream().buffered(CHUNK)
                receipt.buffer = ByteArray(CHUNK)
                if (receipt.offer.files.isNotEmpty()) {
                    approvedBatchId = receipt.wireId
                    approvedFiles.addAll(receipt.offer.files.drop(1))
                }
            } catch (_: Exception) {
                discard(receipt, TransferStatus.Failed, "Couldn't start the download")
                report("Couldn't start the download.")
                return@synchronized receipt to "FILE_DECLINE"
            }
            receipt.progress.status(TransferStatus.InProgress)
            report("Downloading ${receipt.offer.name}…")
            receipt to "FILE_ACCEPT"
        }
        try {
            frame(command, receipt.wireId)
        } catch (_: Exception) {
            synchronized(lock) {
                if (incoming === receipt) discard(
                    receipt, TransferStatus.Failed, "Connection interrupted"
                )
            }
            runCatching { socket.close() }
        }
    }

    private fun finish(id: String) {
        val receipt = synchronized(lock) {
            val active = checkNotNull(incoming?.takeIf { it.wireId == id })
            check(active.remaining == 0L)
            if (active.cancelled) {
                discard(active, TransferStatus.Cancelled, "Transfer cancelled")
                null
            } else {
                checkNotNull(active.stream).close()
                active.progress.status(TransferStatus.Saving)
                incoming = null
                active
            }
        }
        if (receipt == null) {
            frame("FILE_FAILED", id)
            return
        }
        val temporary = checkNotNull(receipt.temporary)
        scope.launch {
            val result = runCatching { publish(temporary, receipt.offer.name) }
            result.onSuccess {
                receipt.progress.status(TransferStatus.Completed)
                report("Downloaded ${receipt.offer.name} to ${it}.")
            }.onFailure {
                receipt.progress.status(TransferStatus.Failed, "Couldn't save the download")
                report("Couldn't save ${receipt.offer.name}.")
            }
            runCatching { frame(if (result.isSuccess) "FILE_SAVED" else "FILE_FAILED", id) }
        }.invokeOnCompletion { error ->
            temporary.delete()
            if (error != null) receipt.progress.status(TransferStatus.Failed, "Saving interrupted")
        }
    }

    private fun discard(receipt: Receipt, status: TransferStatus, error: String) {
        incoming = null
        receipt.progress.status(status, error)
        receipt.timeout?.cancel()
        prompt(receipt.offer, false)
        runCatching { receipt.stream?.close() }
        receipt.temporary?.delete()
    }

    fun close() = synchronized(lock) {
        closed = true
        approvedFiles.clear()
        approvedBatchId = null
        outgoingBatch?.accepted?.cancel()
        incoming?.let { discard(it, TransferStatus.Failed, "Connection interrupted") }
        outgoing?.progress?.status(TransferStatus.Failed, "Connection interrupted")
        outgoing?.accepted?.cancel()
        outgoing?.saved?.cancel()
    }

    private fun frame(
        command: String,
        id: String,
        flush: Boolean = true,
        delivery: Delivery? = null,
        body: DataOutputStream.() -> Unit = {},
    ) {
        synchronized(socket) {
            if (delivery?.stage?.get() == TransferStatus.Cancelled) throw TransferCancelled()
            output.writeUTF(command)
            output.writeUTF(id)
            output.body()
            if (flush) output.flush()
        }
    }

    private companion object {
        val COMMANDS = setOf(
            "FILE_OFFER",
            "FILE_BATCH_OFFER",
            "FILE_BATCH_END",
            "FILE_ACCEPT",
            "FILE_DECLINE",
            "FILE_DATA",
            "FILE_END",
            "FILE_CANCEL",
            "FILE_SAVED",
            "FILE_FAILED"
        )
        val illegal = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')
        fun validBatch(files: List<FileDetails>): Boolean =
            files.size in 2..1000 && files.all { validName(it.name) && it.size >= 0 } &&
                runCatching { files.fold(0L) { total, file -> Math.addExact(total, file.size) } }.isSuccess

        fun validName(name: String) =
            name.isNotBlank() && name.length <= 200 && !name.endsWith('.') && !name.endsWith(' ') && name.none { it in illegal || it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
    }
}
