package application.phoneconnect.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.formatTransferBytes
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.pairing.PhoneConnectController

@Composable
internal fun AppDialogs(
    state: AppState,
    controller: PhoneConnectController,
    ensureLocalNetworkAccess: (() -> Unit) -> Unit,
) {
    state.incomingFiles.firstOrNull()?.let { file ->
        IncomingFileDialog(file, controller)
    }
    state.pairAgainDevice?.let { pc ->
        AlertDialog(
            onDismissRequest = controller::dismissPairAgain,
            title = { Text("Pair with ${pc.name} again") },
            text = {
                Text(
                    "This PC no longer trusts this phone. On Windows, select Create pairing code. " +
                        "Then scan the QR or enter the short code here.",
                )
            },
            confirmButton = { TextButton(controller::dismissPairAgain) { Text("OK") } },
        )
    }
    state.scannedOffer?.let { offer ->
        AlertDialog(
            onDismissRequest = controller::cancelScannedDevice,
            title = { Text("Pair with ${offer.device.name}?") },
            text = {
                Text(
                    "Windows PC · ${offer.endpoint.host}\nDevice ${offer.device.id.take(
                        DeviceIdentity.DISPLAY_ID_LENGTH,
                    )}\n" +
                        "Identity ${
                            offer.certificateFingerprint.take(
                                FINGERPRINT_DISPLAY_LENGTH,
                            )
                        }\nOnly confirm a PC you recognize.",
                )
            },
            confirmButton = {
                TextButton({ ensureLocalNetworkAccess(controller::confirmScannedDevice) }) {
                    Text(
                        "Confirm pairing",
                    )
                }
            },
            dismissButton = { TextButton(controller::cancelScannedDevice) { Text("Cancel") } },
        )
    }
    state.incomingDevice?.let { device ->
        AlertDialog(
            onDismissRequest = { controller.approveIncomingDevice(false) },
            title = { Text("Trust ${device.name}?") },
            text = {
                Text(
                    "Android phone · ${device.id.take(
                        DeviceIdentity.DISPLAY_ID_LENGTH,
                    )}\nApprove only if you just started pairing on this phone.",
                )
            },
            confirmButton = { TextButton({ controller.approveIncomingDevice(true) }) { Text("Trust phone") } },
            dismissButton = { TextButton({ controller.approveIncomingDevice(false) }) { Text("Reject") } },
        )
    }
}

@Composable
private fun IncomingFileDialog(
    file: IncomingFile,
    controller: PhoneConnectController,
) {
    AlertDialog(
        onDismissRequest = { controller.approveIncomingFile(file.id, false) },
        title = { Text(if (file.files.isEmpty()) "Download incoming file?" else "Download ${file.files.size} files?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${file.sender.name} wants to send you")
                if (file.files.isEmpty()) {
                    Text("${file.name}\n${formatTransferBytes(file.size)}")
                } else {
                    Text("${file.files.size} files · ${formatTransferBytes(file.files.sumOf { it.size })} total")
                    file.files.forEach { Text("${it.name} · ${formatTransferBytes(it.size)}") }
                }
            }
        },
        confirmButton = {
            TextButton({
                controller.approveIncomingFile(
                    file.id,
                    true,
                )
            }) { Text(if (file.files.isEmpty()) "Download" else "Download all") }
        },
        dismissButton = {
            TextButton({
                controller.approveIncomingFile(
                    file.id,
                    false,
                )
            }) { Text("Decline") }
        },
    )
}

private const val FINGERPRINT_DISPLAY_LENGTH = 12
