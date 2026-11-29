package application.phoneconnect.files.transport

import application.phoneconnect.files.FileDetails
import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.TransferDirection
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferRequest
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.model.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.File
import java.util.UUID

internal class FileReceiver(
    private val session: Files,
) {
    fun receiveData(
        id: String,
        input: DataInputStream,
    ) {
        val count = input.readInt()
        val receipt =
            synchronized(session.lock) {
                val active = checkNotNull(session.incoming?.takeIf { it.wireId == id && it.buffer != null })
                require(count in 1..CHUNK && count <= active.remaining)
                active
            }
        val chunk = checkNotNull(receipt.buffer)
        input.readFully(chunk, 0, count)
        synchronized(session.lock) {
            if (session.incoming !== receipt) return
            receipt.remaining -= count
            if (!receipt.cancelled) {
                checkNotNull(receipt.stream).write(chunk, 0, count)
                receipt.progress.transferred(receipt.offer.size - receipt.remaining)
            }
        }
    }

    fun offer(
        id: String,
        name: String,
        size: Long,
        sender: DeviceIdentity,
        files: List<FileDetails> = emptyList(),
    ) {
        var autoApproveId: String? = null
        val accepted =
            synchronized(session.lock) {
                val ready = !session.closed && session.incoming == null
                val validFile = validName(name) && size >= 0
                val batchAllowed = files.isEmpty() || session.approvedBatchId == null
                if (!ready || !validFile || !batchAllowed) {
                    false
                } else {
                    val autoApprove = matchApprovedFile(name, size, files)
                    val offer = IncomingFile(UUID.randomUUID().toString(), sender, name, size, files)
                    val progress =
                        TransferProgressTracker(
                            TransferProgress(
                                TransferRequest(offer.id, session.host.localId, name, size),
                                direction = TransferDirection.Receiving,
                                peer = sender,
                            ),
                            session.host.scope,
                            session.host.progress,
                        )
                    val receipt = FileReceipt(offer, id, progress)
                    session.incoming = receipt
                    progress.status(TransferStatus.Queued)
                    if (autoApprove) autoApproveId = offer.id else session.host.prompt(receipt.offer, true)
                    receipt.timeout =
                        session.host.scope.launch {
                            delay(60_000)
                            decide(receipt.offer.id, false)
                        }
                    true
                }
            }
        if (!accepted) session.frame("FILE_DECLINE", id)
        autoApproveId?.let { decide(it, true) }
    }

    private fun matchApprovedFile(
        name: String,
        size: Long,
        files: List<FileDetails>,
    ): Boolean {
        val autoApprove = files.isEmpty() && session.approvedFiles.firstOrNull() == FileDetails(name, size)
        if (autoApprove) {
            session.approvedFiles.removeFirst()
        } else {
            session.approvedFiles.clear()
            session.approvedBatchId = null
        }
        return autoApprove
    }

    fun decide(
        id: String,
        approve: Boolean,
    ) {
        val (receipt, command) =
            synchronized(session.lock) {
                val receipt =
                    session.incoming?.takeIf { it.offer.id == id && it.stream == null && !it.cancelled }
                        ?: return
                receipt.timeout?.cancel()
                session.host.prompt(receipt.offer, false)
                if (!approve) {
                    discard(receipt, TransferStatus.Cancelled, "Download declined or expired")
                    return@synchronized receipt to "FILE_DECLINE"
                }
                try {
                    val temporary = File.createTempFile("session.incoming-", ".part", session.host.directory)
                    receipt.temporary = temporary
                    receipt.stream = temporary.outputStream().buffered(CHUNK)
                    receipt.buffer = ByteArray(CHUNK)
                    if (receipt.offer.files.isNotEmpty()) {
                        session.approvedBatchId = receipt.wireId
                        session.approvedFiles.addAll(receipt.offer.files.drop(1))
                    }
                } catch (_: Exception) {
                    discard(receipt, TransferStatus.Failed, "Couldn't start the download")
                    session.host.report("Couldn't start the download.")
                    return@synchronized receipt to "FILE_DECLINE"
                }
                receipt.progress.status(TransferStatus.InProgress)
                session.host.report("Downloading ${receipt.offer.name}…")
                receipt to "FILE_ACCEPT"
            }
        try {
            session.frame(command, receipt.wireId)
        } catch (_: Exception) {
            synchronized(session.lock) {
                if (session.incoming === receipt) {
                    discard(
                        receipt,
                        TransferStatus.Failed,
                        "Connection interrupted",
                    )
                }
            }
            runCatching { session.socket.close() }
        }
    }

    fun finish(id: String) {
        val receipt =
            synchronized(session.lock) {
                val active = checkNotNull(session.incoming?.takeIf { it.wireId == id })
                check(active.remaining == 0L)
                if (active.cancelled) {
                    discard(active, TransferStatus.Cancelled, "Transfer cancelled")
                    null
                } else {
                    checkNotNull(active.stream).close()
                    active.progress.status(TransferStatus.Saving)
                    session.incoming = null
                    active
                }
            }
        if (receipt == null) {
            session.frame("FILE_FAILED", id)
            return
        }
        val temporary = checkNotNull(receipt.temporary)
        session.host.scope
            .launch {
                val result = runCatching { session.host.publish(temporary, receipt.offer.name) }
                result
                    .onSuccess {
                        receipt.progress.status(TransferStatus.Completed)
                        session.host.report("Downloaded ${receipt.offer.name} to $it.")
                    }.onFailure {
                        if (it is CancellationException) throw it
                        receipt.progress.status(TransferStatus.Failed, "Couldn't save the download")
                        session.host.report("Couldn't save ${receipt.offer.name}.")
                    }
                runCatching { session.frame(if (result.isSuccess) "FILE_SAVED" else "FILE_FAILED", id) }
            }.invokeOnCompletion { error ->
                temporary.delete()
                if (error != null) {
                    receipt.progress.status(TransferStatus.Failed, "Saving interrupted")
                    runCatching { session.frame("FILE_FAILED", id) }
                }
            }
    }

    fun discard(
        receipt: FileReceipt,
        status: TransferStatus,
        error: String,
    ) {
        session.incoming = null
        receipt.progress.status(status, error)
        receipt.timeout?.cancel()
        session.host.prompt(receipt.offer, false)
        runCatching { receipt.stream?.close() }
        receipt.temporary?.delete()
    }
}
