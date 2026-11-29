package application.phoneconnect.files.transport

import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.CompletableDeferred
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference

internal class FileDelivery(
    val id: String,
    val progress: TransferProgressTracker,
) {
    val accepted = CompletableDeferred<Boolean>()
    val saved = CompletableDeferred<Boolean>()
    val stage = AtomicReference(TransferStatus.Queued)

    @Volatile
    var source: InputStream? = null

    fun cancel(remote: Boolean): Boolean {
        var previous: TransferStatus
        do {
            previous = stage.get()
            val sending = previous == TransferStatus.Queued || previous == TransferStatus.InProgress
            val remotelySaving = remote && previous == TransferStatus.Saving
            if (!sending && !remotelySaving) {
                return false
            }
        } while (!stage.compareAndSet(previous, TransferStatus.Cancelled))
        progress.status(
            TransferStatus.Cancelled,
            if (remote) "Cancelled by the receiving device" else "Transfer cancelled",
        )
        accepted.complete(false)
        saved.complete(false)
        return true
    }

    fun beginTransfer() {
        if (!stage.compareAndSet(TransferStatus.Queued, TransferStatus.InProgress)) throw FileTransferCancelled()
    }

    fun decline() {
        if (stage.get() == TransferStatus.Cancelled) throw FileTransferCancelled()
        stage.set(TransferStatus.Cancelled)
        progress.status(TransferStatus.Cancelled, "Download declined or expired")
    }

    fun failed() {
        if (stage.get() == TransferStatus.Cancelled) {
            progress.status(TransferStatus.Cancelled, "Transfer cancelled")
        } else {
            stage.set(TransferStatus.Failed)
            progress.status(TransferStatus.Failed, "Transfer interrupted")
        }
    }
}
