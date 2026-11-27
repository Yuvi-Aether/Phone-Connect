package application.phoneconnect.control

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun ControlTab(
    state: PairingState,
    controller: PhoneConnectController,
) {
    val connected =
        state.connections
            .filter { it.status == ConnectionStatus.Connected }
            .map { it.deviceId }
            .toSet()
    val peers = state.trustedDevices.filter { it.identity.id in connected }
    Text(
        "Control",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    if (peers.isEmpty()) {
        Text(
            "Connect a trusted device from Devices to start.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    peers.forEach { peer ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(peer.identity.name, style = MaterialTheme.typography.titleLarge)
                if (peer.identity.id !in state.remotePeers) {
                    Text("Update both apps and reconnect to use Control.")
                    return@Column
                }
                val control =
                    state.remoteSessions.find { it.peerId == peer.identity.id && it.feature == RemoteFeature.Control }
                Text("PC touchpad and keyboard", style = MaterialTheme.typography.titleMedium)
                when (control?.phase) {
                    RemotePhase.AwaitingConsent -> {
                        Text("Allow ${peer.identity.name} to move the pointer, click, scroll, and type on this PC?")
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button({
                                controller.approveRemote(
                                    peer.identity.id,
                                    RemoteFeature.Control,
                                    true,
                                )
                            }) { Text("Allow once") }
                            OutlinedButton({
                                controller.setAlwaysAllowControl(peer.identity.id, true)
                                controller.approveRemote(
                                    peer.identity.id,
                                    RemoteFeature.Control,
                                    true,
                                )
                            }) { Text("Always allow") }
                            OutlinedButton({
                                controller.approveRemote(
                                    peer.identity.id,
                                    RemoteFeature.Control,
                                    false,
                                )
                            }) { Text("Decline") }
                        }
                        Text(
                            "Always allow skips future PC control approvals for this paired phone. Turn it off in Settings.",
                        )
                    }

                    RemotePhase.Active -> {
                        Text("Remote control active")
                        Button({
                            controller.stopRemote(
                                peer.identity.id,
                                RemoteFeature.Control,
                            )
                        }) { Text("Stop control") }
                    }

                    else -> {
                        Text("Request control from the phone’s Control tab. Windows will ask you to allow it here.")
                    }
                }
            }
        }
    }
}
