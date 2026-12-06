package application.phoneconnect.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.pairing.ThemePreference
import org.jetbrains.compose.resources.painterResource
import phoneconnect.shared.generated.resources.Res
import phoneconnect.shared.generated.resources.github_mark

@Composable
internal fun SettingsTab(
    state: AppState,
    controller: PhoneConnectController,
    name: String,
    onNameChange: (String) -> Unit,
) {
    Text("Appearance", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemePreference.entries.forEach { theme ->
            FilterChip(
                state.theme == theme,
                { controller.setTheme(theme) },
                { Text(theme.name) },
            )
        }
    }
    HorizontalDivider()
    Text("Device name", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    OutlinedTextField(
        name,
        { onNameChange(it.take(DeviceIdentity.MAX_NAME_LENGTH)) },
        label = { Text("Device name") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        { controller.rename(name) },
        enabled = name.isNotBlank(),
    ) { Text("Save name") }
    HorizontalDivider()
    Text("Clipboard", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    ClipboardSettings(state, controller)
}

@Composable
internal fun GitHubCredit(onError: (String) -> Unit) {
    val uriHandler = LocalUriHandler.current
    HorizontalDivider()
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(
            onClick = {
                runCatching { uriHandler.openUri("https://github.com/Yuvi-Aether") }
                    .onFailure { onError("Cannot open GitHub. Visit github.com/Yuvi-Aether in your browser.") }
            },
        ) {
            Icon(
                painterResource(Res.drawable.github_mark),
                contentDescription = "GitHub",
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Text("Yuvi-Aether", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ClipboardSettings(
    state: AppState,
    controller: PhoneConnectController,
) {
    Text(
        if (state.device.platform ==
            DevicePlatform.Windows
        ) {
            "Copy text on this PC to sync it to connected phones. Phone Connect can stay minimized."
        } else {
            "To send text from this phone, open Phone Connect and tap Send clipboard."
        },
        color = MaterialTheme.colorScheme.onBackground,
    )
    if (state.device.platform == DevicePlatform.Windows) {
        ClipboardSwitch("Sync PC clipboard to phone", state.syncClipboardToPhone, controller::setSyncClipboardToPhone)
        Text(
            "Sync starts with your next copy. It sends new text copied in other Windows apps to connected phones.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    ClipboardSwitch("Automatically copy received text", state.autoCopyClipboard, controller::setAutoCopyClipboard)
    Text(
        if (state.device.platform ==
            DevicePlatform.Android
        ) {
            "While connected, text is ready to paste in other apps. " +
                "A connection notification keeps receiving active in the background."
        } else {
            "While connected, text is ready to paste in other apps. Keep Phone Connect running or minimized."
        },
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        "The latest five received items stay in clipboard history until you remove them or restart the app.",
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        "PC control is in Control. Screen sharing is in Screen.",
        color = MaterialTheme.colorScheme.onBackground,
    )
}

@Composable
private fun ClipboardSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground)
        Switch(checked, onCheckedChange, Modifier.semantics { contentDescription = label })
    }
}
