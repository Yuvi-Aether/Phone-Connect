package application.phoneconnect.navigation

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.formatTransferBytes
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController

@Composable
internal fun AppDialogs(
    state: PairingState,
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
                    "This PC no longer trusts this phone. On Windows, select Create pairing code. Then scan the QR or enter the short code here.",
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
                    "Windows PC · ${offer.endpoint.host}\nDevice ${offer.device.id.take(8)}\n" + "Identity ${
                        offer.certificateFingerprint.take(
                            12,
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
                    "Android phone · ${device.id.take(8)}\nApprove only if you just started pairing on this phone.",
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
        title = { Text("Download incoming file?") },
        text = {
            Text(
                "${file.sender.name} wants to send you\n${file.name}\n${
                    formatTransferBytes(
                        file.size,
                    )
                }",
            )
        },
        confirmButton = {
            TextButton({
                controller.approveIncomingFile(
                    file.id,
                    true,
                )
            }) { Text("Download") }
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
