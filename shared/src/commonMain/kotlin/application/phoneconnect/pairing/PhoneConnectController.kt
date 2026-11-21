package application.phoneconnect.pairing

import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.model.TransferProgress
import kotlinx.coroutines.flow.StateFlow

enum class ThemePreference { System, Light, Dark }

data class IncomingFile(val id: String, val sender: DeviceIdentity, val name: String, val size: Long)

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
)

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
    fun revoke(deviceId: String)
    fun rename(name: String)
    fun setTheme(theme: ThemePreference)
    fun reportError(message: String)
    fun close()
}
