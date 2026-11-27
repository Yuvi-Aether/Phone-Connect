package application.phoneconnect.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.devices.ConnectedDevices
import application.phoneconnect.devices.connectedDevices
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
internal fun HomeTab(
    state: PairingState,
    controller: PhoneConnectController,
    onSendFile: (String) -> Unit,
    onSendClipboard: (String) -> Unit,
    onNavigate: (AppTab) -> Unit,
) {
    Text("Welcome home", style = MaterialTheme.typography.headlineMedium)
    if (state.connectedDevices().isEmpty()) {
        WelcomeCard(state) { onNavigate(AppTab.Devices) }
    } else {
        ConnectedDevices(state, controller, onSendFile, onSendClipboard)
    }
    Text("What would you like to do?", style = MaterialTheme.typography.titleMedium)
    HomeShortcuts(onNavigate)
}

@Composable
private fun WelcomeCard(
    state: PairingState,
    onOpenDevices: () -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Ready when you are", style = MaterialTheme.typography.titleLarge)
            Text(
                if (state.trustedDevices.isEmpty()) {
                    "Pair your phone and PC to get started."
                } else {
                    "Trusted devices: ${state.trustedDevices.size}. Share and control over your local connection."
                },
            )
            Button(onOpenDevices) {
                Text(if (state.trustedDevices.isEmpty()) "Pair a device" else "View devices")
            }
        }
    }
}

@Composable
private fun HomeShortcuts(onNavigate: (AppTab) -> Unit) {
    val shortcuts =
        listOf(
            AppTab.Devices to "Send files and clipboard text",
            AppTab.Control to "Use your phone as a touchpad and keyboard",
            AppTab.GameMode to "Play with your phone controller",
            AppTab.Screen to "Mirror your phone on the PC",
            AppTab.Webcam to "Use your phone camera on the PC",
        )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 720.dp) 3 else 2
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (row in shortcuts.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((destination, description) in row) {
                        Card(
                            onClick = { onNavigate(destination) },
                            modifier = Modifier.weight(1f).heightIn(min = 132.dp),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    destination.label,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Text(description, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
