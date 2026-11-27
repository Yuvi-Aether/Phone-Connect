package application.phoneconnect.gamepad

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
internal fun GamepadTab(
    state: PairingState,
    controller: PhoneConnectController,
    openGamepad: (() -> Unit)?,
    setupContent: @Composable () -> Unit,
) {
    val sessions = state.remoteSessions.filter { it.feature == RemoteFeature.GameMode }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            setupContent()
            if (openGamepad != null) {
                Button(openGamepad) { Text("Open GameMode") }
            } else if (sessions.isEmpty()) {
                Text("Open GameMode on each paired phone and tap Connect PC.")
            } else {
                sessions.forEach { session ->
                    val paired = state.trustedDevices.find { it.identity.id == session.peerId }
                    val phone = paired?.identity?.name ?: "Phone"
                    if (session.phase == RemotePhase.AwaitingConsent) {
                        if (paired?.alwaysAllowGamepad == true) {
                            Text("Connecting a controller from $phone…")
                        } else {
                            Text("Allow $phone to connect a game controller?")
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Button({ controller.approveRemote(session.peerId, session.feature, true) }) {
                                    Text("Allow once")
                                }
                                OutlinedButton({ controller.setAlwaysAllowGamepad(session.peerId, true) }) {
                                    Text("Allow always")
                                }
                                OutlinedButton({ controller.approveRemote(session.peerId, session.feature, false) }) {
                                    Text("Decline")
                                }
                            }
                        }
                    } else {
                        Text("Controller connected from $phone")
                        val udp = session.gamepadUdp
                        Text(
                            if (udp == null) {
                                "Local network · TLS"
                            } else {
                                val received = udp.receivedHz?.let { " · $it updates/s received" }.orEmpty()
                                "Local network · UDP · ${udp.targetHz} Hz target$received"
                            },
                        )
                        OutlinedButton({ controller.stopRemote(session.peerId, session.feature) }) { Text("Disconnect") }
                    }
                }
            }
            if (openGamepad == null) {
                state.trustedDevices.filter { it.alwaysAllowGamepad }.forEach { phone ->
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${phone.identity.name} can connect automatically")
                        OutlinedButton({ controller.setAlwaysAllowGamepad(phone.identity.id, false) }) {
                            Text("Revoke")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun GamepadConnection(
    pcs: List<DeviceIdentity>,
    session: RemoteSessionState?,
    connect: (DeviceIdentity) -> Unit,
    disconnect: () -> Unit,
) {
    var choosePc by remember { mutableStateOf(false) }
    if (session != null) {
        OutlinedButton(disconnect) {
            Text(if (session.phase == RemotePhase.Active) "Disconnect" else "Waiting for PC · Cancel")
        }
        if (session.phase == RemotePhase.Active) {
            val udp = session.gamepadUdp
            Text(if (udp == null) "TLS" else "UDP · ${udp.targetHz} Hz target")
        }
    } else {
        Box {
            OutlinedButton(
                onClick = {
                    val pc = pcs.singleOrNull()
                    if (pc != null) connect(pc) else choosePc = true
                },
                enabled = pcs.isNotEmpty(),
            ) {
                Text(if (pcs.isEmpty()) "Connect PC in Devices" else "Connect PC")
            }
            DropdownMenu(choosePc, onDismissRequest = { choosePc = false }) {
                pcs.forEach { pc ->
                    DropdownMenuItem(
                        text = { Text(pc.name) },
                        onClick = {
                            choosePc = false
                            connect(pc)
                        },
                    )
                }
            }
        }
    }
}
