package application.phoneconnect.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToLong

@Composable
internal fun TransferCard(
    transfer: TransferProgress,
    onCancel: () -> Unit,
) {
    val sending = transfer.direction == TransferDirection.Sending
    val peer = transfer.peer?.name.orEmpty()
    val percent =
        if (transfer.request.sizeBytes == 0L) {
            (transfer.fraction * 100).toInt()
        } else {
            (transfer.bytesTransferred.toDouble() / transfer.request.sizeBytes * 100).toInt()
        }
    val status = transfer.statusText(sending, peer)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(transfer.request.fileName, style = MaterialTheme.typography.titleMedium)
            Text(status)
            LinearProgressIndicator(
                progress = { transfer.fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "$percent% · ${formatTransferBytes(transfer.bytesTransferred)} of " +
                    formatTransferBytes(
                        transfer.request.sizeBytes,
                    ),
            )
            if (transfer.status == TransferStatus.InProgress) {
                val remaining =
                    transfer.remainingSeconds
                        ?.let { " · About ${formatTransferTime(it)} left" }
                        .orEmpty()
                Text(
                    "${formatTransferBytes(transfer.bytesPerSecond)}/s$remaining",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (transfer.canCancel) {
                TextButton(onClick = onCancel) { Text("Cancel transfer") }
            }
        }
    }
}

private fun TransferProgress.statusText(
    sending: Boolean,
    peer: String,
): String =
    when (status) {
        TransferStatus.Queued -> if (sending) "Waiting for download approval" else "Waiting for your approval"
        TransferStatus.InProgress -> if (sending) "Sending to $peer" else "Receiving from $peer"
        TransferStatus.Saving -> if (sending) "Waiting for $peer to save the file…" else "Saving download…"
        TransferStatus.Completed -> if (sending) "Sent to $peer" else "Downloaded from $peer"
        TransferStatus.Failed -> error ?: "Transfer failed"
        TransferStatus.Cancelled -> error ?: "Transfer cancelled"
    }

internal fun formatTransferBytes(bytes: Long): String {
    if (bytes < BYTES_PER_KILOBYTE) return "$bytes B"
    val (divisor, unit) =
        when {
            bytes < BYTES_PER_MEGABYTE -> BYTES_PER_KILOBYTE to "KB"
            bytes < BYTES_PER_GIGABYTE -> BYTES_PER_MEGABYTE to "MB"
            else -> BYTES_PER_GIGABYTE to "GB"
        }
    val tenths = (bytes.toDouble() * DECIMAL_TENTHS / divisor).roundToLong()
    return "${tenths / DECIMAL_TENTHS}.${tenths % DECIMAL_TENTHS} $unit"
}

private fun formatTransferTime(seconds: Long): String =
    when {
        seconds < SECONDS_PER_MINUTE -> "${seconds}s"
        seconds < SECONDS_PER_HOUR -> "${seconds / SECONDS_PER_MINUTE}m ${seconds % SECONDS_PER_MINUTE}s"
        else -> "${seconds / SECONDS_PER_HOUR}h ${seconds % SECONDS_PER_HOUR / SECONDS_PER_MINUTE}m"
    }

private const val BYTES_PER_KILOBYTE = 1000L
private const val BYTES_PER_MEGABYTE = 1000000L
private const val BYTES_PER_GIGABYTE = 1000000000L
private const val DECIMAL_TENTHS = 10
private const val SECONDS_PER_MINUTE = 60
private const val SECONDS_PER_HOUR = 3600
