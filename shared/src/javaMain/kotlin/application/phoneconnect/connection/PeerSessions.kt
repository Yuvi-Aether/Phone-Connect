package application.phoneconnect.connection

import application.phoneconnect.clipboard.CLIPBOARD_HISTORY_LIMIT
import application.phoneconnect.clipboard.transport.Clipboard
import application.phoneconnect.control.PcInput
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.transport.RemoteSession
import application.phoneconnect.files.transport.Files
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.publicKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket

internal class PeerSessions(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<PairingState>,
    private val scope: CoroutineScope,
    private val sessions: ConcurrentHashMap<String, SSLSocket>,
    private val saveDownload: ((File, String) -> String)? = null,
    private val copyReceivedClipboard: ((String) -> Unit)? = null,
    private val pcInput: PcInput? = null,
    private val openGamepad: (() -> PcGamepad)? = null,
) {
    private val fileSessions = ConcurrentHashMap<SSLSocket, Files>()
    private val clipboardSessions = ConcurrentHashMap<SSLSocket, Clipboard>()
    private val remoteSessions = ConcurrentHashMap<SSLSocket, RemoteSession>()
    private val inputLock = Any()
    private var inputOwner: SSLSocket? = null
    private val webcamLock = Any()
    private var webcamOwner: SSLSocket? = null
    private val clipboardReceiptLock = Any()

    fun attach(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        protocol: String,
        trustedPhoneKey: String? = null,
    ) {
        val baseProtocol = protocol.removeSuffix(FILE_BATCH_SUFFIX)
        if (baseProtocol != PROTOCOL) attachFiles(socket, output, remote, protocol.endsWith(FILE_BATCH_SUFFIX))
        if (baseProtocol in GAMEPAD_PROTOCOLS ||
            baseProtocol in listOf(CLIPBOARD_PROTOCOL, CONTROL_PROTOCOL, WEBCAM_PROTOCOL)
        ) {
            attachClipboard(socket, output, remote)
        }
        if (baseProtocol in GAMEPAD_PROTOCOLS || baseProtocol in listOf(CONTROL_PROTOCOL, WEBCAM_PROTOCOL)) {
            attachRemote(socket, output, remote, baseProtocol, trustedPhoneKey)
        }
    }

    fun handle(
        socket: SSLSocket,
        command: String,
        input: DataInputStream,
        remote: DeviceIdentity,
    ): Boolean =
        fileSessions[socket]?.handle(command, input, transferSender(remote)) == true ||
            clipboardSessions[socket]?.handle(command, input, transferSender(remote)) == true ||
            remoteSessions[socket]?.handle(command, input) == true

    fun close(socket: SSLSocket) {
        fileSessions.remove(socket)?.close()
        clipboardSessions.remove(socket)?.close()
        remoteSessions.remove(socket)?.close()
        refreshRemotePeers()
        refreshClipboardState()
    }

    fun closeRemote(socket: SSLSocket) {
        remoteSessions.remove(socket)?.close()
        refreshRemotePeers()
    }

    fun close() {
        remoteSessions.values.forEach { it.close() }
    }

    private fun transferSender(remote: DeviceIdentity): DeviceIdentity =
        mutableState.value.trustedDevices
            .firstOrNull { it.identity.id == remote.id }
            ?.identity ?: remote

    private fun attachRemote(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        protocol: String,
        trustedPhoneKey: String? = null,
    ): RemoteSession {
        val session =
            RemoteSession(
                remote.id,
                store.identity().platform,
                socket,
                output,
                scope,
                { feature, next ->
                    mutableState.update { state ->
                        state.copy(
                            remoteSessions =
                                state.remoteSessions.filterNot { it.peerId == remote.id && it.feature == feature } +
                                    listOfNotNull(
                                        next,
                                    ),
                            screenFrames =
                                if (feature == RemoteFeature.Screen &&
                                    next == null
                                ) {
                                    state.screenFrames - remote.id
                                } else {
                                    state.screenFrames
                                },
                            webcamFrames =
                                if (feature == RemoteFeature.Webcam &&
                                    next == null
                                ) {
                                    state.webcamFrames - remote.id
                                } else {
                                    state.webcamFrames
                                },
                            webcamSwitchingCamera =
                                if (feature == RemoteFeature.Webcam &&
                                    next == null
                                ) {
                                    false
                                } else {
                                    state.webcamSwitchingCamera
                                },
                        )
                    }
                },
                { feature, bytes ->
                    mutableState.update {
                        if (feature == RemoteFeature.Webcam) {
                            it.copy(webcamFrames = it.webcamFrames + (remote.id to bytes))
                        } else {
                            it.copy(screenFrames = it.screenFrames + (remote.id to bytes))
                        }
                    }
                },
                { store.trustedDevices().any { it.identity.id == remote.id && it.alwaysAllowControl } },
                {
                    synchronized(inputLock) {
                        if (pcInput == null || (inputOwner != null && inputOwner !== socket)) {
                            false
                        } else {
                            inputOwner = socket
                            true
                        }
                    }
                },
                {
                    synchronized(inputLock) {
                        if (inputOwner === socket) {
                            runCatching { pcInput?.release() }
                            inputOwner = null
                        }
                    }
                },
                { event -> synchronized(inputLock) { if (inputOwner === socket) pcInput?.apply(event) } },
                ::reportError,
                protocol == WEBCAM_PROTOCOL || protocol in GAMEPAD_PROTOCOLS,
                {
                    synchronized(webcamLock) {
                        if (webcamOwner != null && webcamOwner !== socket) {
                            false
                        } else {
                            webcamOwner = socket
                            true
                        }
                    }
                },
                { synchronized(webcamLock) { if (webcamOwner === socket) webcamOwner = null } },
                gamepadEnabled = protocol in GAMEPAD_PROTOCOLS,
                gamepadGuideEnabled = protocol == GAMEPAD_GUIDE_PROTOCOL || protocol == GAMEPAD_UDP_PROTOCOL,
                gamepadUdpEnabled = protocol == GAMEPAD_UDP_PROTOCOL,
                openGamepad = openGamepad,
                canGamepadAutomatically = {
                    trustedPhoneKey != null &&
                        store.trustedDevices().any {
                            it.identity.id == remote.id && it.publicKey == trustedPhoneKey && it.alwaysAllowGamepad
                        }
                },
            )
        remoteSessions[socket] = session
        refreshRemotePeers()
        return session
    }

    private fun refreshRemotePeers() {
        mutableState.update { state ->
            state.copy(
                remotePeers = sessions.filterValues { remoteSessions.containsKey(it) }.keys.toSet(),
                gamepadPeers = sessions.filterValues { remoteSessions[it]?.gamepadEnabled == true }.keys.toSet(),
                webcamPeers = sessions.filterValues { remoteSessions[it]?.webcamEnabled == true }.keys.toSet(),
            )
        }
    }

    fun remote(peerId: String): RemoteSession? = sessions[peerId]?.let(remoteSessions::get)

    fun requestRemote(
        peerId: String,
        feature: RemoteFeature,
    ) {
        remote(peerId)?.request(feature)
            ?: reportError("Connect and update both apps to use ${feature.name}.")
    }

    fun approveRemote(
        peerId: String,
        feature: RemoteFeature,
        approve: Boolean,
    ) {
        remote(peerId)?.approve(feature, approve)
    }

    fun stopRemote(
        peerId: String,
        feature: RemoteFeature,
    ) {
        remote(peerId)?.stop(feature)
    }

    fun sendRemoteInput(
        peerId: String,
        input: RemoteInput,
    ) {
        remote(peerId)?.sendInput(input)
    }

    fun sendGamepad(
        peerId: String,
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) {
        remote(peerId)?.sendGamepad(sessionId, input, suspended)
    }

    fun startScreen(peerId: String) {
        remote(peerId)?.startScreen()
    }

    fun sendScreenFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) {
        remote(peerId)?.sendFrame(frame, sessionId)
    }

    fun startWebcam(peerId: String) {
        remote(peerId)?.startWebcam()
    }

    fun sendWebcamFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) {
        remote(peerId)?.sendWebcamFrame(frame, sessionId)
    }

    fun setWebcamCamera(frontCamera: Boolean) {
        if (mutableState.value.device.platform != DevicePlatform.Android) return
        mutableState.update { state ->
            state.copy(
                webcamFrontCamera = frontCamera,
                webcamSwitchingCamera =
                    state.webcamSwitchingCamera ||
                        (
                            state.webcamFrontCamera != frontCamera &&
                                state.remoteSessions.any {
                                    it.feature == RemoteFeature.Webcam &&
                                        it.phase == RemotePhase.Active
                                }
                        ),
            )
        }
    }

    fun setWebcamMirrored(mirrored: Boolean) {
        if (mutableState.value.device.platform == DevicePlatform.Android) {
            mutableState.update {
                it.copy(
                    webcamMirrored = mirrored,
                )
            }
        }
    }

    fun setWebcamSwitchingCamera() {
        mutableState.update { it.copy(webcamSwitchingCamera = true) }
    }

    fun webcamCameraReady(
        frontCamera: Boolean,
        frameRate: Int,
    ) {
        require(frameRate == 30 || frameRate == 60) { "Unsupported camera frame rate" }
        mutableState.update {
            if (it.webcamFrontCamera == frontCamera) {
                it.copy(
                    webcamFrameRate = frameRate,
                    webcamSwitchingCamera = false,
                )
            } else {
                it
            }
        }
    }

    private fun attachClipboard(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
    ): Clipboard {
        val clipboard =
            Clipboard(socket, output, scope, remote, { received ->
                // Serialize receipts across peers so the clipboard matches the newest history item.
                synchronized(clipboardReceiptLock) {
                    mutableState.update { state ->
                        state.copy(
                            clipboardHistory =
                                (listOf(received) + state.clipboardHistory.filterNot { it.id == received.id }).take(
                                    CLIPBOARD_HISTORY_LIMIT,
                                ),
                        )
                    }
                    if (mutableState.value.autoCopyClipboard && copyReceivedClipboard != null) {
                        try {
                            copyReceivedClipboard.invoke(received.text)
                            reportError("Clipboard from ${received.sender.name} is ready to paste.")
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            reportError(
                                "Received clipboard text. Automatic copy failed; use Copy in clipboard history.",
                            )
                        }
                    }
                }
            }, ::refreshClipboardState, ::reportError)
        clipboardSessions[socket] = clipboard
        refreshClipboardState()
        return clipboard
    }

    private fun refreshClipboardState() {
        mutableState.update { state ->
            val active =
                sessions.mapNotNull { (id, socket) -> clipboardSessions[socket]?.let { id to it } }
            state.copy(
                clipboardPeers = active.map { (id, _) -> id }.toSet(),
                clipboardSending =
                    active
                        .filter { (_, clipboard) -> clipboard.isSending }
                        .map { (id, _) -> id }
                        .toSet(),
            )
        }
    }

    fun sendClipboard(
        deviceId: String,
        text: String,
    ): Boolean {
        val clipboard = sessions[deviceId]?.let(clipboardSessions::get)
        if (clipboard == null) {
            reportError(
                if (sessions.containsKey(deviceId)) {
                    "Update Phone Connect on both devices to share clipboard text."
                } else {
                    "Connect to the device before sending the clipboard."
                },
            )
        } else {
            return clipboard.send(text)
        }
        return false
    }

    fun dismissClipboard(id: String) {
        mutableState.update { state ->
            state.copy(clipboardHistory = state.clipboardHistory.filterNot { it.id == id })
        }
    }

    fun clearClipboardHistory() {
        mutableState.update { it.copy(clipboardHistory = emptyList()) }
    }

    private fun attachFiles(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        batchEnabled: Boolean,
    ): Files? {
        val save = saveDownload ?: return null
        return Files(
            socket = socket,
            output = output,
            directory = store.directory,
            scope = scope,
            publish = save,
            prompt = { offer, show ->
                mutableState.update { state ->
                    state.copy(
                        incomingFiles =
                            if (show) {
                                state.incomingFiles + offer
                            } else {
                                state.incomingFiles.filterNot { it.id == offer.id }
                            },
                    )
                }
            },
            report = ::reportError,
            localId = store.id,
            peer = remote,
            batchEnabled = batchEnabled,
            onProgress = { progress ->
                mutableState.update { state ->
                    val updated =
                        if (state.transfers.any { it.request.id == progress.request.id }) {
                            state.transfers.map { if (it.request.id == progress.request.id) progress else it }
                        } else {
                            state.transfers + progress
                        }
                    val (active, finished) = updated.partition { it.isActive }
                    state.copy(transfers = finished.takeLast(10) + active)
                }
            },
        ).also { fileSessions[socket] = it }
    }

    fun sendFile(
        deviceId: String,
        name: String,
        size: Long,
        open: () -> InputStream,
    ): Job? {
        val files = sessions[deviceId]?.let(fileSessions::get)
        if (files == null) {
            reportError(
                if (sessions.containsKey(deviceId)) {
                    "Update Phone Connect on both devices to send files."
                } else {
                    "Connect to the device before sending a file."
                },
            )
            return null
        }
        return files.send(name, size, open)
    }

    fun sendFiles(deviceId: String, selected: List<SelectedFile>): Job? {
        if (selected.isEmpty()) return null
        if (selected.size == 1) {
            val file = selected.single()
            return sendFile(deviceId, file.name, file.size, file.open)
        }
        val files = sessions[deviceId]?.let(fileSessions::get)
        if (files == null) {
            reportError("Connect to the device and update both apps before sending multiple files.")
            return null
        }
        return files.sendBatch(selected)
    }

    fun approveIncomingFile(
        id: String,
        approve: Boolean,
    ) {
        scope.launch { fileSessions.values.forEach { it.decide(id, approve) } }
    }

    fun cancelTransfer(id: String) {
        scope.launch { fileSessions.values.forEach { it.cancel(id) } }
    }

    private fun reportError(message: String) {
        mutableState.update { it.copy(message = message) }
    }
}
