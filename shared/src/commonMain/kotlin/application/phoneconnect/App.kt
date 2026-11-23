package application.phoneconnect

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeContentPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import application.phoneconnect.clipboard.ClipboardHistory
import application.phoneconnect.files.TransferCard
import application.phoneconnect.files.formatTransferBytes
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.pairing.PAIRING_CODE_LENGTH
import application.phoneconnect.pairing.formatPairingCode
import application.phoneconnect.pairing.isShortPairingCode
import application.phoneconnect.pairing.normalizePairingCode
import application.phoneconnect.control.ControlTab
import application.phoneconnect.control.ControlScreen
import application.phoneconnect.control.MirroringTab
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.webcam.WebcamTab

@Composable
fun App(
    controller: PhoneConnectController,
    onScanQrCode: () -> Unit = {},
    qrContent: @Composable (String) -> Unit = {},
    ensureLocalNetworkAccess: (() -> Unit) -> Unit = { it() },
    onSendFile: (String) -> Unit = {},
    onSendClipboard: (String) -> Unit = {},
    onCopyClipboard: (String) -> Unit = {},
    onStartScreen: (String) -> Unit = {},
    onStartWebcam: (String, Boolean) -> Unit = { _, _ -> },
    onOpenUsbSettings: () -> Unit = {},
    webcamContent: @Composable () -> Unit = {},
) {
    val state by controller.state.collectAsState()
    val dark = when (state.theme) {
        ThemePreference.System -> isSystemInDarkTheme()
        ThemePreference.Light -> false
        ThemePreference.Dark -> true
    }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        var tab by remember { mutableStateOf(AppTab.Devices) }
        var host by remember { mutableStateOf("") }
        var name by remember(state.device.name) { mutableStateOf(state.device.name) }
        var manualCode by remember { mutableStateOf("") }
        var manualAddress by remember { mutableStateOf("") }
        var showManual by remember { mutableStateOf(false) }
        var showAddress by remember { mutableStateOf(false) }
        val scrollState = rememberScrollState()
        LaunchedEffect(tab) { scrollState.scrollTo(0) }
        val newestTransferId = state.transfers.lastOrNull()?.request?.id
        LaunchedEffect(newestTransferId) {
            if (newestTransferId != null) scrollState.animateScrollTo(0)
        }
        LaunchedEffect(state.receivedClipboard?.id) {
            if (state.receivedClipboard != null) scrollState.animateScrollTo(0)
        }
        LaunchedEffect(state.localAddresses) {
            if (host !in state.localAddresses) host = state.localAddresses.firstOrNull().orEmpty()
        }
        if (tab == AppTab.Control && state.device.platform == DevicePlatform.Android) {
            ControlScreen(state, controller, onBack = { tab = AppTab.Devices }, onOpenScreen = { tab = AppTab.Screen })
        } else {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeContentPadding()
                .padding(24.dp).verticalScroll(scrollState), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Phone Connect", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.onBackground)
                Text(state.device.name, color = MaterialTheme.colorScheme.onBackground)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTab.entries.forEach { item ->
                        val feature = when (item) {
                            AppTab.Control -> RemoteFeature.Control
                            AppTab.Screen -> RemoteFeature.Screen
                            AppTab.Webcam -> RemoteFeature.Webcam
                            else -> null
                        }
                        val pending = state.remoteSessions.count { it.feature == feature && it.phase == RemotePhase.AwaitingConsent }
                        FilterChip(tab == item, { tab = item }, { Text(if (pending == 0) item.name else "${item.name} ($pending)") })
                    }
                }
                state.message?.let { message -> Card(Modifier.fillMaxWidth()) { Text(message, Modifier.padding(16.dp)) } }
                if (tab == AppTab.Control) {
                    ControlTab(state, controller)
                } else if (tab == AppTab.Screen) {
                    MirroringTab(state, controller, onStartScreen)
                } else if (tab == AppTab.Webcam) {
                    WebcamTab(state, controller, onStartWebcam, webcamContent)
                } else {
                    ClipboardHistory(state.clipboardHistory, onCopyClipboard,
                        controller::dismissClipboard, controller::clearClipboardHistory)
                    state.transfers.asReversed().forEach { transfer ->
                        TransferCard(transfer) { controller.cancelTransfer(transfer.request.id) }
                    }
                    if (tab == AppTab.Settings) {
                        Text("Appearance", color = MaterialTheme.colorScheme.onBackground)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemePreference.entries.forEach { theme ->
                                FilterChip(state.theme == theme, { controller.setTheme(theme) }, { Text(theme.name) })
                            }
                        }
                        OutlinedTextField(name, { name = it.take(64) }, label = { Text("Device name") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth())
                        Button({ controller.rename(name) }, enabled = name.isNotBlank()) { Text("Save name") }
                        Text(if (state.device.platform == DevicePlatform.Windows)
                            "Copy text on this PC to sync it to connected phones. Phone Connect can stay minimized."
                            else "To send text from this phone, open Phone Connect and tap Send clipboard.",
                            color = MaterialTheme.colorScheme.onBackground)
                        if (state.device.platform == DevicePlatform.Windows) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Sync PC clipboard to phone", Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.onBackground)
                                Switch(state.syncClipboardToPhone, controller::setSyncClipboardToPhone,
                                    Modifier.semantics { contentDescription = "Sync PC clipboard to phone" })
                            }
                            Text("Sync starts with your next copy. It sends new text copied in other Windows apps to connected phones.",
                                color = MaterialTheme.colorScheme.onBackground)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Automatically copy received text", Modifier.weight(1f),
                                color = MaterialTheme.colorScheme.onBackground)
                            Switch(state.autoCopyClipboard, controller::setAutoCopyClipboard,
                                Modifier.semantics { contentDescription = "Automatically copy received text" })
                        }
                        Text(if (state.device.platform == DevicePlatform.Android)
                            "While connected, text is ready to paste in other apps. A connection notification keeps receiving active in the background."
                            else "While connected, text is ready to paste in other apps. Keep Phone Connect running or minimized.",
                            color = MaterialTheme.colorScheme.onBackground)
                        Text("The latest five received items stay in clipboard history until you remove them or restart the app.",
                            color = MaterialTheme.colorScheme.onBackground)
                        Text("PC control is in Control. Screen sharing is in Screen.",
                            color = MaterialTheme.colorScheme.onBackground)
                    } else {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Pair a device", style = MaterialTheme.typography.titleLarge)
                            Text("Use the same local network or USB tethering. Confirm the device on both screens.")
                                if (state.device.platform == DevicePlatform.Windows) {
                                    Text("PC address")
                                    state.localAddresses.forEach { address ->
                                        FilterChip(host == address, { host = address }, { Text(address) })
                                    }
                                    if (state.localAddresses.isEmpty()) Text("Waiting for a local network address…")
                                    Button({ controller.createPairingCode(host) }, enabled = host.isNotEmpty()) { Text("Create pairing code") }
                                    state.offer?.let { offer ->
                                        state.manualCode?.let { code ->
                                            Text("Pairing code", style = MaterialTheme.typography.labelLarge)
                                            Text(formatPairingCode(code), style = MaterialTheme.typography.headlineMedium,
                                                fontFamily = FontFamily.Monospace)
                                        }
                                        Text("Enter the code on your phone or scan the QR below. Both expire after two minutes.")
                                        qrContent(offer.encode())
                                        Text("PC identity: ${offer.device.id.take(8)} · ${offer.certificateFingerprint.take(12)}")
                                    }
                                    Text("If the phone cannot connect, allow Phone Connect through Windows Firewall on private networks.")
                                } else {
                                    Button(onScanQrCode, enabled = !state.busy && !state.findingPc) { Text("Scan PC QR code") }
                                    TextButton({ showManual = !showManual }) { Text("Enter pairing code") }
                                    if (showManual) {
                                        OutlinedTextField(manualCode, {
                                            manualCode = normalizePairingCode(it).take(PAIRING_CODE_LENGTH)
                                        }, label = { Text("12-character pairing code") }, singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Characters,
                                                autoCorrectEnabled = false,
                                            ),
                                            enabled = !state.findingPc, modifier = Modifier.fillMaxWidth())
                                        TextButton({
                                            showAddress = !showAddress
                                            if (!showAddress) manualAddress = ""
                                        }, enabled = !state.findingPc) {
                                            Text(if (showAddress) "Find PC automatically" else "Enter PC address instead")
                                        }
                                        if (showAddress) {
                                            OutlinedTextField(manualAddress, { manualAddress = it.take(15) },
                                                label = { Text("PC address shown on Windows") }, singleLine = true,
                                                enabled = !state.findingPc, modifier = Modifier.fillMaxWidth())
                                        }
                                        OutlinedButton({
                                            val code = manualCode
                                            val address = manualAddress
                                            ensureLocalNetworkAccess { controller.findPcByCode(code, address) }
                                        }, enabled = isShortPairingCode(manualCode) && !state.busy && !state.findingPc &&
                                            (!showAddress || manualAddress.isNotBlank())) {
                                            Text(if (state.findingPc) "Finding PC…" else "Find PC")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text("Trusted devices", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                    if (tab == AppTab.Devices) {
                        if (state.device.platform == DevicePlatform.Android) {
                            TextButton(onOpenUsbSettings) { Text("USB tethering settings") }
                        } else {
                            Text("PC network addresses: ${state.localAddresses.joinToString()}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                    if (state.trustedDevices.isEmpty()) Text("No paired devices yet.", color = MaterialTheme.colorScheme.onBackground)
                    if (state.busy) Text("Connecting… Approve the phone on the PC if prompted.", color = MaterialTheme.colorScheme.onBackground)
                    state.trustedDevices.forEach { trusted ->
                        val connection = state.connections.find { it.deviceId == trusted.identity.id }
                        var address by remember(trusted.identity.id) { mutableStateOf("") }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(trusted.identity.name, style = MaterialTheme.typography.titleMedium)
                                Text("${trusted.identity.platform} · ${trusted.identity.id.take(8)}")
                                Text(connection?.detail ?: "Trusted · Disconnected")
                                if (tab == AppTab.Settings && state.device.platform == DevicePlatform.Windows) {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Text("Always allow PC control", Modifier.weight(1f))
                                        Switch(trusted.alwaysAllowControl,
                                            { controller.setAlwaysAllowControl(trusted.identity.id, it) },
                                            Modifier.semantics { contentDescription = "Always allow PC control from ${trusted.identity.name}" })
                                    }
                                    Text("Turning this off also stops current PC control.", style = MaterialTheme.typography.bodySmall)
                                }
                                if (connection?.status == ConnectionStatus.Connected) {
                                    Button({ onSendFile(trusted.identity.id) }) { Text("Send file") }
                                    Button({ onSendClipboard(trusted.identity.id) },
                                        enabled = trusted.identity.id in state.clipboardPeers &&
                                            trusted.identity.id !in state.clipboardSending) {
                                        Text(if (trusted.identity.id in state.clipboardSending) "Sending clipboard…" else "Send clipboard")
                                    }
                                    if (trusted.identity.id !in state.clipboardPeers) {
                                        Text("Update both apps to share clipboard text.")
                                    } else if (state.device.platform == DevicePlatform.Windows && state.syncClipboardToPhone) {
                                        Text("Clipboard sync on · Copy text on this PC, then paste on your phone.")
                                    }
                                    OutlinedButton({ controller.disconnect(trusted.identity.id) }) { Text("Disconnect") }
                                } else if (state.device.platform == DevicePlatform.Android) {
                                    if (tab == AppTab.Devices) {
                                        OutlinedTextField(address, { address = it.take(15) }, singleLine = true,
                                            label = { Text("PC network address (optional)") },
                                            placeholder = { Text(trusted.endpoint?.host.orEmpty()) }, modifier = Modifier.fillMaxWidth())
                                    }
                                    Button({ ensureLocalNetworkAccess {
                                        if (address.isBlank()) controller.connect(trusted.identity.id)
                                        else controller.connectToAddress(trusted.identity.id, address)
                                    } },
                                        enabled = !state.busy && !state.findingPc) { Text("Connect") }
                                } else Text(
                                    "Reconnect from the phone. If this PC is missing from the phone’s trusted devices, create a new pairing code."
                                )
                                TextButton({ controller.revoke(trusted.identity.id) }) { Text("Revoke pairing") }
                            }
                        }
                    }
                }
            }
        }
        state.incomingFiles.firstOrNull()?.let { file ->
            AlertDialog(
                onDismissRequest = { controller.approveIncomingFile(file.id, false) },
                title = { Text("Download incoming file?") },
                text = { Text("${file.sender.name} wants to send you\n${file.name}\n${formatTransferBytes(file.size)}") },
                confirmButton = { TextButton({ controller.approveIncomingFile(file.id, true) }) { Text("Download") } },
                dismissButton = { TextButton({ controller.approveIncomingFile(file.id, false) }) { Text("Decline") } },
            )
        }
        state.pairAgainDevice?.let { pc ->
            AlertDialog(
                onDismissRequest = controller::dismissPairAgain,
                title = { Text("Pair with ${pc.name} again") },
                text = { Text("This PC no longer trusts this phone. On Windows, select Create pairing code. Then scan the QR or enter the short code here.") },
                confirmButton = { TextButton(controller::dismissPairAgain) { Text("OK") } },
            )
        }
        state.scannedOffer?.let { offer ->
            AlertDialog(onDismissRequest = controller::cancelScannedDevice,
                title = { Text("Pair with ${offer.device.name}?") },
                text = { Text("Windows PC · ${offer.endpoint.host}\nDevice ${offer.device.id.take(8)}\n" +
                    "Identity ${offer.certificateFingerprint.take(12)}\nOnly confirm a PC you recognize.") },
                confirmButton = { TextButton({ ensureLocalNetworkAccess(controller::confirmScannedDevice) }) { Text("Confirm pairing") } },
                dismissButton = { TextButton(controller::cancelScannedDevice) { Text("Cancel") } })
        }
        state.incomingDevice?.let { device ->
            AlertDialog(onDismissRequest = { controller.approveIncomingDevice(false) },
                title = { Text("Trust ${device.name}?") },
                text = { Text("Android phone · ${device.id.take(8)}\nApprove only if you just started pairing on this phone.") },
                confirmButton = { TextButton({ controller.approveIncomingDevice(true) }) { Text("Trust phone") } },
                dismissButton = { TextButton({ controller.approveIncomingDevice(false) }) { Text("Reject") } })
        }
    }
}

private enum class AppTab { Devices, Control, Screen, Webcam, Settings }
