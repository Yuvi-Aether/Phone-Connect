package application.phoneconnect.pairing

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.model.AppState
import kotlinx.coroutines.flow.StateFlow

enum class ThemePreference { System, Light, Dark }

interface PhoneConnectController :
    PairingActions,
    SharingActions,
    RemoteControlActions,
    VideoActions,
    SettingsActions {
    val state: StateFlow<AppState>

    fun disconnect(deviceId: String)

    fun revoke(deviceId: String)

    fun reportError(message: String)

    fun close()
}
