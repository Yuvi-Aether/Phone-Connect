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
    val status =
        when (transfer.status) {
            TransferStatus.Queued -> if (sending) "Waiting for download approval" else "Waiting for your approval"
            TransferStatus.InProgress -> if (sending) "Sending to $peer" else "Receiving from $peer"
            TransferStatus.Saving -> if (sending) "Waiting for $peer to save the file…" else "Saving download…"
            TransferStatus.Completed -> if (sending) "Sent to $peer" else "Downloaded from $peer"
            TransferStatus.Failed -> transfer.error ?: "Transfer failed"
            TransferStatus.Cancelled -> transfer.error ?: "Transfer cancelled"
        }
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

internal fun formatTransferBytes(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    val (divisor, unit) =
        when {
            bytes < 1_000_000 -> 1_000L to "KB"
            bytes < 1_000_000_000 -> 1_000_000L to "MB"
            else -> 1_000_000_000L to "GB"
        }
    val tenths = (bytes.toDouble() * 10 / divisor).roundToLong()
    return "${tenths / 10}.${tenths % 10} $unit"
}

private fun formatTransferTime(seconds: Long): String =
    when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${seconds % 3600 / 60}m"
    }
