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
import application.phoneconnect.devices.connectedDevices
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.pairing.PhoneConnectController

@Composable
fun ControlTab(
    state: AppState,
    controller: PhoneConnectController,
) {
    val peers = state.connectedDevices()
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
                        ControlConsent(peer.identity, controller)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlConsent(
    peer: DeviceIdentity,
    controller: PhoneConnectController,
) {
    Text("Allow ${peer.name} to move the pointer, click, scroll, and type on this PC?")
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Button({
            controller.approveRemote(
                peer.id,
                RemoteFeature.Control,
                true,
            )
        }) { Text("Allow once") }
        OutlinedButton({
            controller.setAlwaysAllowControl(peer.id, true)
            controller.approveRemote(
                peer.id,
                RemoteFeature.Control,
                true,
            )
        }) { Text("Always allow") }
        OutlinedButton({
            controller.approveRemote(
                peer.id,
                RemoteFeature.Control,
                false,
            )
        }) { Text("Decline") }
    }
    Text(
        "Always allow skips future PC control approvals for this paired phone. " +
            "Turn it off in Settings.",
    )
}
