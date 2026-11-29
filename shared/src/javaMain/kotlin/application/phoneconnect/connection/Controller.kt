package application.phoneconnect.connection

import application.phoneconnect.control.PcInput
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.pairing.PairingActions
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.pairing.RemoteControlActions
import application.phoneconnect.pairing.SettingsActions
import application.phoneconnect.pairing.SharingActions
import application.phoneconnect.pairing.VideoActions
import application.phoneconnect.security.InstallationStore
import java.io.File
import java.io.InputStream
import javax.net.ssl.SSLContext

class Controller private constructor(
    private val runtime: ConnectionRuntime,
) : PhoneConnectController,
    PairingActions by runtime.pairing,
    SharingActions by runtime.features,
    RemoteControlActions by runtime.features.control,
    VideoActions by runtime.features.video,
    SettingsActions by runtime.settings {
    override val state = runtime.state

    constructor(
        store: InstallationStore,
        serverContext: SSLContext? = null,
        serverFingerprint: String? = null,
        listenPort: Int = DEFAULT_PORT,
        now: () -> Long = System::currentTimeMillis,
        saveDownload: ((File, String) -> String)? = null,
        fileTransferEnabled: Boolean = true,
        clipboardEnabled: Boolean = true,
        copyReceivedClipboard: ((String) -> Unit)? = null,
        pcInput: PcInput? = null,
        remoteEnabled: Boolean = true,
        webcamEnabled: Boolean = true,
        openGamepad: (() -> PcGamepad)? = null,
        gamepadEnabled: Boolean = openGamepad != null,
    ) : this(
        ConnectionRuntime(
            store,
            serverContext,
            serverFingerprint,
            listenPort,
            now,
            saveDownload,
            fileTransferEnabled,
            clipboardEnabled,
            copyReceivedClipboard,
            pcInput,
            remoteEnabled,
            webcamEnabled,
            openGamepad,
            gamepadEnabled,
        ),
    )

    fun sendGamepad(
        peerId: String,
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) = runtime.features.control.sendGamepad(peerId, sessionId, input, suspended)

    fun setWebcamSwitchingCamera() = runtime.features.video.setWebcamSwitchingCamera()

    fun webcamCameraReady(
        frontCamera: Boolean,
        frameRate: Int,
    ) = runtime.features.video.webcamCameraReady(frontCamera, frameRate)

    fun sendFile(
        deviceId: String,
        name: String,
        size: Long,
        open: () -> InputStream,
    ) = runtime.features.files.sendFile(deviceId, name, size, open)

    fun sendFiles(
        deviceId: String,
        files: List<SelectedFile>,
    ) = runtime.features.files.sendFiles(deviceId, files)

    override fun disconnect(deviceId: String) = runtime.disconnect(deviceId)

    override fun revoke(deviceId: String) = runtime.revoke(deviceId)

    override fun reportError(message: String) = runtime.reportError(message)

    override fun close() = runtime.close()

    companion object {
        const val DEFAULT_PORT = 47589
    }
}
