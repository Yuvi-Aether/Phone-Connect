package application.phoneconnect.clipboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun ClipboardHistory(
    history: List<ReceivedClipboard>,
    onCopy: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    if (history.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Clipboard history",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "${history.size} of $CLIPBOARD_HISTORY_LIMIT items · Newest first",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            TextButton(onClear) { Text("Clear all") }
        }
        history.forEach { clipboard ->
            ClipboardCard(clipboard, { onCopy(clipboard.text) }, { onRemove(clipboard.id) })
        }
    }
}

@Composable
private fun ClipboardCard(
    clipboard: ReceivedClipboard,
    onCopy: () -> Unit,
    onRemove: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Clipboard from ${clipboard.sender.name}",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(clipboard.text.take(CLIPBOARD_PREVIEW_LENGTH), maxLines = 6, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onCopy) { Text("Copy") }
                TextButton(onRemove) { Text("Remove") }
            }
        }
    }
}

private const val CLIPBOARD_PREVIEW_LENGTH = 1200
