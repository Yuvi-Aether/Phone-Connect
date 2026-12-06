package application.phoneconnect.model

import application.phoneconnect.clipboard.ReceivedClipboard
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.ThemePreference

data class AppState(
    val device: DeviceIdentity,
    val trustedDevices: List<TrustedDevice> = emptyList(),
    val connections: List<ConnectionState> = emptyList(),
    val localAddresses: List<String> = emptyList(),
    val offer: PairingPayload? = null,
    val manualCode: String? = null,
    val scannedOffer: PairingPayload? = null,
    val incomingDevice: DeviceIdentity? = null,
    val pairAgainDevice: DeviceIdentity? = null,
    val busy: Boolean = false,
    val findingPc: Boolean = false,
    val message: String? = null,
    val messageRevision: Long = 0,
    val theme: ThemePreference = ThemePreference.System,
    val incomingFiles: List<IncomingFile> = emptyList(),
    val transfers: List<TransferProgress> = emptyList(),
    val clipboardPeers: Set<String> = emptySet(),
    val clipboardSending: Set<String> = emptySet(),
    val clipboardHistory: List<ReceivedClipboard> = emptyList(),
    val autoCopyClipboard: Boolean = true,
    val syncClipboardToPhone: Boolean = true,
    val remotePeers: Set<String> = emptySet(),
    val gamepadPeers: Set<String> = emptySet(),
    val remoteSessions: List<RemoteSessionState> = emptyList(),
    val screenFrames: Map<String, ByteArray> = emptyMap(),
    val webcamPeers: Set<String> = emptySet(),
    val webcamFrames: Map<String, ByteArray> = emptyMap(),
    val webcamFrontCamera: Boolean = true,
    val webcamFrameRate: Int = 30,
    val webcamMirrored: Boolean = false,
    val webcamSwitchingCamera: Boolean = false,
) {
    val receivedClipboard: ReceivedClipboard? get() = clipboardHistory.firstOrNull()

    internal fun withMessage(message: String?): AppState =
        copy(message = message, messageRevision = messageRevision + 1)

    internal fun withConnection(
        id: String,
        status: ConnectionStatus,
        detail: String,
    ): AppState =
        copy(
            connections = connections.filterNot { it.deviceId == id } + ConnectionState(id, status, detail),
        )
}
