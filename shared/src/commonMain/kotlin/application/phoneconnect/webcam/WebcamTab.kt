package application.phoneconnect.webcam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
fun WebcamTab(
    state: PairingState,
    controller: PhoneConnectController,
    onStart: (String, Boolean) -> Unit,
    cameraContent: @Composable () -> Unit,
) {
    val phone = state.device.platform == DevicePlatform.Android
    val connected =
        state.connections
            .filter { it.status == ConnectionStatus.Connected }
            .map { it.deviceId }
            .toSet()
    val peers = state.trustedDevices.filter { it.identity.id in connected }
    Text(
        "Webcam",
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
    )
    if (peers.isEmpty()) {
        Text(
            "No connected devices.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    if (phone && peers.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                state.webcamFrontCamera,
                { controller.setWebcamCamera(true) },
                { Text("Front") },
                enabled = !state.webcamSwitchingCamera,
            )
            FilterChip(
                !state.webcamFrontCamera,
                { controller.setWebcamCamera(false) },
                { Text("Rear") },
                enabled = !state.webcamSwitchingCamera,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Mirror video",
                Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Switch(
                state.webcamMirrored,
                controller::setWebcamMirrored,
                Modifier.semantics { contentDescription = "Mirror shared camera video" },
            )
        }
        Text(
            "Frame rate: Automatic",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    if (!phone) {
        Text(
            "Choose Phone Connect Camera in your meeting app.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    peers.forEach { peer ->
        val id = peer.identity.id
        val session =
            state.remoteSessions.find { it.peerId == id && it.feature == RemoteFeature.Webcam }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(peer.identity.name, style = MaterialTheme.typography.titleMedium)
                when {
                    id !in state.webcamPeers -> {
                        Text("Update both apps to use Webcam.")
                    }

                    session?.phase == RemotePhase.Active -> {
                        Text(if (phone && state.webcamSwitchingCamera) "Switching camera…" else "Sharing camera")
                        Button({
                            controller.stopRemote(
                                id,
                                RemoteFeature.Webcam,
                            )
                        }) { Text("Stop webcam") }
                    }

                    session?.phase == RemotePhase.AwaitingConsent -> {
                        Text("Allow this PC to use your camera?")
                        Button({ onStart(id, state.webcamFrontCamera) }) { Text("Allow and start") }
                        OutlinedButton({
                            controller.approveRemote(
                                id,
                                RemoteFeature.Webcam,
                                false,
                            )
                        }) { Text("Decline") }
                    }

                    session?.phase == RemotePhase.Requesting -> {
                        Text("Waiting for permission on the phone…")
                        OutlinedButton({
                            controller.stopRemote(
                                id,
                                RemoteFeature.Webcam,
                            )
                        }) { Text("Cancel") }
                    }

                    else -> {
                        Button({
                            if (phone) {
                                onStart(
                                    id,
                                    state.webcamFrontCamera,
                                )
                            } else {
                                controller.requestRemote(id, RemoteFeature.Webcam)
                            }
                        }) {
                            Text(if (phone) "Start webcam" else "Request phone camera")
                        }
                    }
                }
            }
        }
    }
    if (!phone) cameraContent()
}
