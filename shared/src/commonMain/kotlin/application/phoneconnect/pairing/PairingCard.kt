package application.phoneconnect.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import application.phoneconnect.model.DevicePlatform

internal class PairingInputs {
    var host by mutableStateOf("")
    var manualCode by mutableStateOf("")
    var manualAddress by mutableStateOf("")
    var showManual by mutableStateOf(false)
    var showAddress by mutableStateOf(false)
    var expanded by mutableStateOf(false)
}

@Composable
internal fun PairingCard(
    state: PairingState,
    controller: PhoneConnectController,
    inputs: PairingInputs,
    onScanQrCode: () -> Unit,
    qrContent: @Composable (String) -> Unit,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    LaunchedEffect(state.localAddresses) {
        if (inputs.host !in state.localAddresses) inputs.host = state.localAddresses.firstOrNull().orEmpty()
    }
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val firstDevice = state.trustedDevices.isEmpty()
            PairingHeader(firstDevice, inputs)
            if (firstDevice || inputs.expanded) {
                Text("Use the same local network or USB tethering. Confirm the device on both screens.")
                if (state.device.platform == DevicePlatform.Windows) {
                    PcPairing(state, controller, inputs, qrContent)
                } else {
                    PhonePairing(state, controller, inputs, onScanQrCode, ensureLocalNetworkAccess)
                }
            }
        }
    }
}

@Composable
private fun PairingHeader(
    firstDevice: Boolean,
    inputs: PairingInputs,
) {
    Text(
        if (firstDevice) "Pair a device" else "Add another device",
        style = MaterialTheme.typography.titleLarge,
    )
    if (!firstDevice) {
        TextButton({ inputs.expanded = !inputs.expanded }) {
            Text(if (inputs.expanded) "Hide pairing options" else "Show pairing options")
        }
    }
}

@Composable
private fun PcPairing(
    state: PairingState,
    controller: PhoneConnectController,
    inputs: PairingInputs,
    qrContent: @Composable (String) -> Unit,
) {
    Text("PC address")
    state.localAddresses.forEach { address ->
        FilterChip(
            inputs.host == address,
            { inputs.host = address },
            { Text(address) },
        )
    }
    if (state.localAddresses.isEmpty()) Text("Waiting for a local network address…")
    Button(
        { controller.createPairingCode(inputs.host) },
        enabled = inputs.host.isNotEmpty(),
    ) { Text("Create pairing code") }
    state.offer?.let { offer ->
        state.manualCode?.let { code ->
            Text(
                "Pairing code",
                style = MaterialTheme.typography.labelLarge,
            )
            Text(
                formatPairingCode(code),
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = FontFamily.Monospace,
            )
        }
        Text(
            "Enter the code on your phone or scan the QR below. Both expire after two minutes.",
        )
        qrContent(offer.encode())
        Text(
            "PC identity: ${offer.device.id.take(8)} · ${
                offer.certificateFingerprint.take(
                    12,
                )
            }",
        )
    }
    Text(
        "If the phone cannot connect, allow Phone Connect through Windows Firewall on private networks.",
    )
}

@Composable
private fun PhonePairing(
    state: PairingState,
    controller: PhoneConnectController,
    inputs: PairingInputs,
    onScanQrCode: () -> Unit,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    Button(
        onScanQrCode,
        enabled = !state.busy && !state.findingPc,
    ) { Text("Scan PC QR code") }
    TextButton({
        inputs.showManual = !inputs.showManual
    }) { Text("Enter pairing code") }
    if (inputs.showManual) ManualPairing(state, controller, inputs, ensureLocalNetworkAccess)
}

@Composable
private fun ManualPairing(
    state: PairingState,
    controller: PhoneConnectController,
    inputs: PairingInputs,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    OutlinedTextField(
        inputs.manualCode,
        {
            inputs.manualCode =
                normalizePairingCode(it).take(
                    PAIRING_CODE_LENGTH,
                )
        },
        label = { Text("12-character pairing code") },
        singleLine = true,
        keyboardOptions =
            KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
            ),
        enabled = !state.findingPc,
        modifier = Modifier.fillMaxWidth(),
    )
    ManualPairingAddress(state.findingPc, inputs)
    OutlinedButton(
        {
            val code = inputs.manualCode
            val address = inputs.manualAddress
            ensureLocalNetworkAccess {
                controller.findPcByCode(
                    code,
                    address,
                )
            }
        },
        enabled =
            isShortPairingCode(inputs.manualCode) && !state.busy && !state.findingPc &&
                (!inputs.showAddress || inputs.manualAddress.isNotBlank()),
    ) {
        Text(if (state.findingPc) "Finding PC…" else "Find PC")
    }
}

@Composable
private fun ManualPairingAddress(
    findingPc: Boolean,
    inputs: PairingInputs,
) {
    TextButton({
        inputs.showAddress = !inputs.showAddress
        if (!inputs.showAddress) inputs.manualAddress = ""
    }, enabled = !findingPc) {
        Text(
            if (inputs.showAddress) "Find PC automatically" else "Enter PC address instead",
        )
    }
    if (inputs.showAddress) {
        OutlinedTextField(
            inputs.manualAddress,
            { inputs.manualAddress = it.take(15) },
            label = { Text("PC address shown on Windows") },
            singleLine = true,
            enabled = !findingPc,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
