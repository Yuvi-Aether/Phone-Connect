package application.phoneconnect.pairing

import application.phoneconnect.clipboard.ReceivedClipboard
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
) {
    val receivedClipboard: ReceivedClipboard? get() = clipboardHistory.firstOrNull()
}

interface PhoneConnectController {
    val state: StateFlow<PairingState>
    fun createPairingCode(host: String)
    fun scanPairingCode(raw: String)
    fun findPcByCode(code: String, host: String = "")
    fun confirmScannedDevice()
    fun cancelScannedDevice()
    fun approveIncomingDevice(approve: Boolean)
    fun dismissPairAgain()
    fun connect(deviceId: String)
    fun disconnect(deviceId: String)
    fun approveIncomingFile(id: String, approve: Boolean)
    fun cancelTransfer(id: String)
    fun sendClipboard(deviceId: String, text: String): Boolean
    fun dismissClipboard(id: String)
    fun clearClipboardHistory()
    fun setAutoCopyClipboard(enabled: Boolean)
    fun setSyncClipboardToPhone(enabled: Boolean)
    fun revoke(deviceId: String)
    fun rename(name: String)
    fun setTheme(theme: ThemePreference)
    fun reportError(message: String)
    fun close()
}
