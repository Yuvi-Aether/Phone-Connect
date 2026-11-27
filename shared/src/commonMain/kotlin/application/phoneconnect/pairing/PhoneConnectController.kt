package application.phoneconnect.pairing

import application.phoneconnect.clipboard.ReceivedClipboard
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.TrustedDevice
import kotlinx.coroutines.flow.StateFlow

enum class ThemePreference { System, Light, Dark }

data class PairingState(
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
}

interface PhoneConnectController {
    val state: StateFlow<PairingState>

    fun createPairingCode(host: String)

    fun scanPairingCode(raw: String)

    fun findPcByCode(
        code: String,
        host: String = "",
    )

    fun confirmScannedDevice()

    fun cancelScannedDevice()

    fun approveIncomingDevice(approve: Boolean)

    fun dismissPairAgain()

    fun connect(deviceId: String)

    fun connectToAddress(
        deviceId: String,
        host: String,
    )

    fun disconnect(deviceId: String)

    fun approveIncomingFile(
        id: String,
        approve: Boolean,
    )

    fun cancelTransfer(id: String)

    fun sendClipboard(
        deviceId: String,
        text: String,
    ): Boolean

    fun dismissClipboard(id: String)

    fun clearClipboardHistory()

    fun setAutoCopyClipboard(enabled: Boolean)

    fun setSyncClipboardToPhone(enabled: Boolean)

    fun revoke(deviceId: String)

    fun rename(name: String)

    fun setTheme(theme: ThemePreference)

    fun reportError(message: String)

    fun close()

    fun requestRemote(
        peerId: String,
        feature: RemoteFeature,
    )

    fun approveRemote(
        peerId: String,
        feature: RemoteFeature,
        approve: Boolean,
    )

    fun setAlwaysAllowControl(
        peerId: String,
        allowed: Boolean,
    )

    fun setAlwaysAllowGamepad(
        peerId: String,
        allowed: Boolean,
    )

    fun stopRemote(
        peerId: String,
        feature: RemoteFeature,
    )

    fun sendRemoteInput(
        peerId: String,
        input: RemoteInput,
    )

    fun startScreen(peerId: String)

    fun sendScreenFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    )

    fun startWebcam(peerId: String)

    fun sendWebcamFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    )

    fun setWebcamCamera(frontCamera: Boolean)

    fun setWebcamMirrored(mirrored: Boolean)
}
