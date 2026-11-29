package application.phoneconnect.pairing

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput

interface PairingActions {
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
}

interface SharingActions {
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
}

interface RemoteControlActions {
    fun requestRemote(
        peerId: String,
        feature: RemoteFeature,
    )

    fun approveRemote(
        peerId: String,
        feature: RemoteFeature,
        approve: Boolean,
    )

    fun stopRemote(
        peerId: String,
        feature: RemoteFeature,
    )

    fun sendRemoteInput(
        peerId: String,
        input: RemoteInput,
    )
}

interface VideoActions {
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

interface SettingsActions {
    fun setAutoCopyClipboard(enabled: Boolean)

    fun setSyncClipboardToPhone(enabled: Boolean)

    fun rename(name: String)

    fun setTheme(theme: ThemePreference)

    fun setAlwaysAllowControl(
        peerId: String,
        allowed: Boolean,
    )

    fun setAlwaysAllowGamepad(
        peerId: String,
        allowed: Boolean,
    )
}
