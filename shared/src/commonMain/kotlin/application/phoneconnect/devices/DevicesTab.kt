package application.phoneconnect.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import application.phoneconnect.clipboard.ClipboardHistory
import application.phoneconnect.files.TransferCard
import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PhoneConnectController

@Composable
internal fun ConnectedDevices(
    state: AppState,
    controller: PhoneConnectController,
    onSendFile: (String) -> Unit,
    onSendClipboard: (String) -> Unit,
) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Connected devices", style = MaterialTheme.typography.titleLarge)
            val devices = state.connectedDevices()
            if (devices.isEmpty()) {
                Text("No devices connected. Open Devices to connect or pair your phone and PC.")
            } else {
                for (trusted in devices) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(trusted.identity.name, style = MaterialTheme.typography.titleMedium)
                        Text(trusted.identity.platform.toString(), style = MaterialTheme.typography.bodySmall)
                        ConnectionBadge(ConnectionStatus.Connected)
                        ConnectedDeviceActions(state, controller, trusted, onSendFile, onSendClipboard)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SharingActivity(
    state: AppState,
    controller: PhoneConnectController,
    onCopyClipboard: (String) -> Unit,
) {
    ClipboardHistory(
        state.clipboardHistory,
        onCopyClipboard,
        controller::dismissClipboard,
        controller::clearClipboardHistory,
    )
    state.transfers.asReversed().forEach { transfer ->
        TransferCard(transfer) { controller.cancelTransfer(transfer.request.id) }
    }
}

@Composable
internal fun TrustedDevices(
    state: AppState,
    controller: PhoneConnectController,
    settings: Boolean,
    onSendFile: (String) -> Unit,
    onSendClipboard: (String) -> Unit,
    onOpenUsbSettings: () -> Unit,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    Text(
        if (settings) "Paired devices" else "Your devices",
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onBackground,
    )
    if (!settings) {
        if (state.device.platform == DevicePlatform.Android) {
            TextButton(onOpenUsbSettings) { Text("USB tethering settings") }
        } else {
            Text(
                "PC network addresses: ${state.localAddresses.joinToString()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
    if (state.trustedDevices.isEmpty()) {
        Text(
            "No paired devices yet.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    if (state.busy) {
        Text(
            "Connecting… Approve the phone on the PC if prompted.",
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
    state.connectedDevicesFirst().forEach { trusted ->
        TrustedDeviceCard(state, controller, trusted, settings, onSendFile, onSendClipboard, ensureLocalNetworkAccess)
    }
}

@Composable
private fun TrustedDeviceCard(
    state: AppState,
    controller: PhoneConnectController,
    trusted: TrustedDevice,
    settings: Boolean,
    onSendFile: (String) -> Unit,
    onSendClipboard: (String) -> Unit,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    val connection =
        state.connections.find { it.deviceId == trusted.identity.id }
    var address by remember(trusted.identity.id) { mutableStateOf("") }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                trusted.identity.name,
                style = MaterialTheme.typography.titleMedium,
            )
            Text("${trusted.identity.platform} · ${trusted.identity.id.take(DeviceIdentity.DISPLAY_ID_LENGTH)}")
            ConnectionBadge(connection?.status)
            if (connection?.status == ConnectionStatus.Connected) {
                Text(connection.detail, style = MaterialTheme.typography.bodySmall)
            }
            if (settings) {
                if (state.device.platform == DevicePlatform.Windows) PcControlPermission(trusted, controller)
            } else if (connection?.status == ConnectionStatus.Connected) {
                ConnectedDeviceActions(state, controller, trusted, onSendFile, onSendClipboard)
            } else if (state.device.platform == DevicePlatform.Android) {
                ReconnectDevice(
                    state,
                    controller,
                    trusted,
                    address,
                    { address = it },
                    ensureLocalNetworkAccess,
                )
            } else {
                Text(
                    "Reconnect from the phone. " +
                        "If this PC is missing from the phone’s trusted devices, create a new pairing code.",
                )
            }
            TextButton({ controller.revoke(trusted.identity.id) }) { Text("Revoke pairing") }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ConnectedDeviceActions(
    state: AppState,
    controller: PhoneConnectController,
    trusted: TrustedDevice,
    onSendFile: (String) -> Unit,
    onSendClipboard: (String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button({ onSendFile(trusted.identity.id) }) { Text("Send files") }
        OutlinedButton(
            { onSendClipboard(trusted.identity.id) },
            enabled =
                trusted.identity.id in state.clipboardPeers &&
                    trusted.identity.id !in state.clipboardSending,
        ) {
            Text(
                if (trusted.identity.id in
                    state.clipboardSending
                ) {
                    "Sending clipboard…"
                } else {
                    "Send clipboard"
                },
            )
        }
    }
    if (trusted.identity.id !in state.clipboardPeers) {
        Text("Update both apps to share clipboard text.")
    } else if (state.device.platform == DevicePlatform.Windows &&
        state.syncClipboardToPhone
    ) {
        Text("Clipboard sync on · Copy text on this PC, then paste on your phone.")
    }
    OutlinedButton({ controller.disconnect(trusted.identity.id) }) {
        Text(
            "Disconnect",
        )
    }
}

internal fun AppState.connectedDevices(): List<TrustedDevice> =
    trustedDevices.filter { device ->
        connections.any { it.deviceId == device.identity.id && it.status == ConnectionStatus.Connected }
    }

internal fun AppState.connectedDevicesFirst(): List<TrustedDevice> {
    val connected = connectedDevices().toSet()
    return trustedDevices.sortedByDescending { it in connected }
}

@Composable
private fun ConnectionBadge(status: ConnectionStatus?) {
    val connected = status == ConnectionStatus.Connected
    val colors = MaterialTheme.colorScheme
    Surface(
        color = if (connected) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (connected) colors.onSecondaryContainer else colors.onSurface,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            when (status) {
                ConnectionStatus.Connected -> "Connected"
                ConnectionStatus.Connecting -> "Connecting…"
                else -> "Offline · Paired"
            },
            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
private fun ReconnectDevice(
    state: AppState,
    controller: PhoneConnectController,
    trusted: TrustedDevice,
    address: String,
    onAddressChange: (String) -> Unit,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    OutlinedTextField(
        address,
        { onAddressChange(it.take(Endpoint.MAX_HOST_LENGTH)) },
        singleLine = true,
        label = { Text("PC network address (optional)") },
        placeholder = { Text(trusted.endpoint?.host.orEmpty()) },
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        {
            ensureLocalNetworkAccess {
                if (address.isBlank()) {
                    controller.connect(trusted.identity.id)
                } else {
                    controller.connectToAddress(
                        trusted.identity.id,
                        address,
                    )
                }
            }
        },
        enabled = !state.busy && !state.findingPc,
    ) { Text("Connect") }
}

@Composable
private fun PcControlPermission(
    trusted: TrustedDevice,
    controller: PhoneConnectController,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Always allow PC control", Modifier.weight(1f))
        Switch(
            trusted.alwaysAllowControl,
            {
                controller.setAlwaysAllowControl(
                    trusted.identity.id,
                    it,
                )
            },
            Modifier.semantics {
                contentDescription =
                    "Always allow PC control from ${trusted.identity.name}"
            },
        )
    }
    Text(
        "Turning this off also stops current PC control.",
        style = MaterialTheme.typography.bodySmall,
    )
}
