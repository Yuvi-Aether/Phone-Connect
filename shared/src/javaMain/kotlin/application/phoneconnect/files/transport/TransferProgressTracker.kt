package application.phoneconnect.files.transport

import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class TransferProgressTracker(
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
    fun status(
        status: TransferStatus,
        error: String? = null,
    ) {
        if (!snapshot.isActive) return
        sampler?.cancel()
        sampler = null
        snapshot =
            snapshot.copy(
                bytesTransferred = bytes,
                status = status,
                error = error,
                bytesPerSecond = 0,
            )
        publish(snapshot)
        if (status == TransferStatus.InProgress) {
            sampledBytes = bytes
            sampledAt = System.nanoTime()
            sampler =
                scope.launch {
                    while (true) {
                        delay(PROGRESS_SAMPLE_MILLIS)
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
