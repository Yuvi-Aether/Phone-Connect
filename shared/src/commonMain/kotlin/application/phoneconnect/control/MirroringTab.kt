package application.phoneconnect.control

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
fun MirroringTab(
    state: PairingState,
    controller: PhoneConnectController,
    onStartScreen: (String) -> Unit,
) {
    val phone = state.device.platform == DevicePlatform.Android
    val connected =
        state.connections
            .filter { it.status == ConnectionStatus.Connected }
            .map { it.deviceId }
            .toSet()
    val peers = state.trustedDevices.filter { it.identity.id in connected }
    Text(
        "Screen mirroring",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    Text(
        "Frame rate: Automatic · Up to 60 fps",
        style = MaterialTheme.typography.bodySmall,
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
                    Text("Update both apps and reconnect to use screen mirroring.")
                    return@Column
                }
                val screen =
                    state.remoteSessions.find { it.peerId == peer.identity.id && it.feature == RemoteFeature.Screen }
                when (screen?.phase) {
                    RemotePhase.AwaitingConsent -> {
                        Text("${peer.identity.name} wants to view your phone screen. Android will ask what to share.")
                        Button({ onStartScreen(peer.identity.id) }) { Text("Choose screen to share") }
                        OutlinedButton({
                            controller.approveRemote(
                                peer.identity.id,
                                RemoteFeature.Screen,
                                false,
                            )
                        }) { Text("Decline") }
                    }

                    RemotePhase.Requesting -> {
                        Text("Waiting for the phone to allow sharing in the Screen tab.")
                    }

                    RemotePhase.Active -> {
                        Text(if (phone) "Screen sharing active" else "Viewing phone screen")
                        Button({
                            controller.stopRemote(
                                peer.identity.id,
                                RemoteFeature.Screen,
                            )
                        }) { Text("Stop mirroring") }
                        if (!phone) {
                            Text(
                                "Phone screen playback is open in a separate window. Close that window to stop sharing.",
                            )
                        }
                    }

                    null -> {
                        Button({
                            if (phone) {
                                onStartScreen(peer.identity.id)
                            } else {
                                controller.requestRemote(peer.identity.id, RemoteFeature.Screen)
                            }
                        }) { Text(if (phone) "Share phone screen" else "Request phone screen") }
                    }
                }
                if (screen?.phase == RemotePhase.Requesting) {
                    TextButton({
                        controller.stopRemote(
                            peer.identity.id,
                            RemoteFeature.Screen,
                        )
                    }) { Text("Cancel request") }
                }
            }
        }
    }
}
