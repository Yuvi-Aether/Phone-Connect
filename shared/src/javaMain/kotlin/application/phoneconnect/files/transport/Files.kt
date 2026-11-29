package application.phoneconnect.files.transport

import application.phoneconnect.files.FileDetails
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.model.DeviceIdentity
import kotlinx.coroutines.Job
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.net.Socket

internal class Files(
    val socket: Socket,
    val output: DataOutputStream,
    val peer: DeviceIdentity,
    val host: FileTransferHost,
    val batchEnabled: Boolean = false,
) {
    val lock = Any()
    var incoming: FileReceipt? = null
    var outgoing: FileDelivery? = null
    var outgoingBatch: FileBatchDelivery? = null
    var approvedBatchId: String? = null
    val approvedFiles = ArrayDeque<FileDetails>()
    var closed = false

    val sender = FileSender(this)
    val receiver = FileReceiver(this)

    fun send(
        name: String,
        size: Long,
        open: () -> InputStream,
    ): Job? = sender.sendOne(name, size, open)

    fun sendBatch(files: List<SelectedFile>): Job? = sender.sendBatch(files)

    fun decide(
        id: String,
        approve: Boolean,
    ) = receiver.decide(id, approve)

    fun handle(
        command: String,
        input: DataInputStream,
        sender: DeviceIdentity,
    ): Boolean {
        if (command !in COMMANDS) return false
        val id = input.readUTF().also { require(it.length == FILE_ID_LENGTH) }
        when (command) {
            "FILE_OFFER" -> {
                receiver.offer(id, input.readUTF(), input.readLong(), sender)
            }

            "FILE_BATCH_OFFER" -> {
                require(batchEnabled)
                val count = input.readInt()
                require(count in 2..MAX_BATCH_FILES)
                val files =
                    List(count) {
                        val name = input.readUTF()
                        require(validName(name))
                        val size = input.readLong()
                        require(size >= 0)
                        FileDetails(name, size)
                    }
                require(validBatch(files))
                receiver.offer(id, files.first().name, files.first().size, sender, files)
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

            "FILE_DATA" -> {
                receiver.receiveData(id, input)
            }

            "FILE_END" -> {
                receiver.finish(id)
            }

            "FILE_CANCEL" -> {
                val delivery =
                    synchronized(lock) {
                        incoming?.takeIf { it.wireId == id }?.let {
                            receiver.discard(it, TransferStatus.Cancelled, "The sender cancelled the transfer")
                        }
                        outgoing?.takeIf { it.id == id }
                    }
                if (delivery?.cancel(remote = true) == true) this.sender.closeSource(delivery)
            }

            "FILE_ACCEPT", "FILE_DECLINE" -> {
                synchronized(lock) {
                    outgoing?.takeIf { it.id == id }?.accepted?.complete(command == "FILE_ACCEPT")
                }
            }

            "FILE_SAVED", "FILE_FAILED" -> {
                synchronized(lock) {
                    outgoing?.takeIf { it.id == id }?.saved?.complete(command == "FILE_SAVED")
                }
            }
        }
        return true
    }

    fun cancel(id: String) {
        val delivery = synchronized(lock) { outgoing?.takeIf { it.id == id } }
        if (delivery != null) {
            if (delivery.cancel(remote = false)) this.sender.closeSource(delivery)
            return
        }
        val (wireId, command) =
            synchronized(lock) {
                val receipt = incoming?.takeIf { it.offer.id == id && !it.cancelled } ?: return
                if (receipt.stream == null) {
                    receiver.discard(receipt, TransferStatus.Cancelled, "Transfer cancelled")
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

    fun close() =
        synchronized(lock) {
            closed = true
            approvedFiles.clear()
            approvedBatchId = null
            outgoingBatch?.accepted?.cancel()
            incoming?.let { receiver.discard(it, TransferStatus.Failed, "Connection interrupted") }
            outgoing?.progress?.status(TransferStatus.Failed, "Connection interrupted")
            outgoing?.accepted?.cancel()
            outgoing?.saved?.cancel()
        }

    fun frame(
        command: String,
        id: String,
        flush: Boolean = true,
        delivery: FileDelivery? = null,
        body: DataOutputStream.() -> Unit = {},
    ) {
        synchronized(socket) {
            if (delivery?.stage?.get() == TransferStatus.Cancelled) throw FileTransferCancelled()
            output.writeUTF(command)
            output.writeUTF(id)
            output.body()
            if (flush) output.flush()
        }
    }

    private companion object {
        val COMMANDS =
            setOf(
                "FILE_OFFER",
                "FILE_BATCH_OFFER",
                "FILE_BATCH_END",
                "FILE_ACCEPT",
                "FILE_DECLINE",
                "FILE_DATA",
                "FILE_END",
                "FILE_CANCEL",
                "FILE_SAVED",
                "FILE_FAILED",
            )
    }
}
