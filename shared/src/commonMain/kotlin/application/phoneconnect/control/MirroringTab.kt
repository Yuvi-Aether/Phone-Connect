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
import application.phoneconnect.devices.connectedDevices
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PhoneConnectController

@Composable
fun MirroringTab(
    state: AppState,
    controller: PhoneConnectController,
    onStartScreen: (String) -> Unit,
) {
    val phone = state.device.platform == DevicePlatform.Android
    val peers = state.connectedDevices()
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
        MirroringDevice(phone, state, peer, controller, onStartScreen)
    }
}

@Composable
private fun ActiveScreenSession(
    peerId: String,
    phone: Boolean,
    controller: PhoneConnectController,
) {
    Text(if (phone) "Screen sharing active" else "Viewing phone screen")
    Button({
        controller.stopRemote(
            peerId,
            RemoteFeature.Screen,
        )
    }) { Text("Stop mirroring") }
    if (!phone) {
        Text(
            "Phone screen playback is open in a separate window. " +
                "Close that window to stop sharing.",
        )
    }
}

@Composable
private fun ScreenSessionActions(
    phone: Boolean,
    peer: DeviceIdentity,
    screen: RemoteSessionState?,
    controller: PhoneConnectController,
    onStartScreen: (String) -> Unit,
) {
    when (screen?.phase) {
        RemotePhase.AwaitingConsent -> {
            Text("${peer.name} wants to view your phone screen. Android will ask what to share.")
            Button({ onStartScreen(peer.id) }) { Text("Choose screen to share") }
            OutlinedButton({
                controller.approveRemote(
                    peer.id,
                    RemoteFeature.Screen,
                    false,
                )
            }) { Text("Decline") }
        }

        RemotePhase.Requesting -> {
            Text("Waiting for the phone to allow sharing in the Screen tab.")
        }

        RemotePhase.Active -> {
            ActiveScreenSession(peer.id, phone, controller)
        }

        null -> {
            Button({
                if (phone) {
                    onStartScreen(peer.id)
                } else {
                    controller.requestRemote(peer.id, RemoteFeature.Screen)
                }
            }) { Text(if (phone) "Share phone screen" else "Request phone screen") }
        }
    }
}

@Composable
private fun MirroringDevice(
    phone: Boolean,
    state: AppState,
    peer: TrustedDevice,
    controller: PhoneConnectController,
    onStartScreen: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(peer.identity.name, style = MaterialTheme.typography.titleLarge)
            if (peer.identity.id !in state.remotePeers) {
                Text("Update both apps and reconnect to use screen mirroring.")
                return@Column
            }
            val screen =
                state.remoteSessions.find { it.peerId == peer.identity.id && it.feature == RemoteFeature.Screen }
            ScreenSessionActions(phone, peer.identity, screen, controller, onStartScreen)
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
