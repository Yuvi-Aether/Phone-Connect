package application.phoneconnect.connection.peers

import application.phoneconnect.clipboard.transport.Clipboard
import application.phoneconnect.connection.transport.CLIPBOARD_PROTOCOLS
import application.phoneconnect.connection.transport.FILE_BATCH_SUFFIX
import application.phoneconnect.connection.transport.PROTOCOL
import application.phoneconnect.connection.transport.REMOTE_PROTOCOLS
import application.phoneconnect.control.PcInput
import application.phoneconnect.control.transport.RemoteSession
import application.phoneconnect.files.transport.Files
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.pairing.SharingActions
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket

internal class PeerSessions(
    val store: InstallationStore,
    val mutableState: MutableStateFlow<AppState>,
    val scope: CoroutineScope,
    val sessions: ConcurrentHashMap<String, SSLSocket>,
    val saveDownload: ((File, String) -> String)? = null,
    val copyReceivedClipboard: ((String) -> Unit)? = null,
    val pcInput: PcInput? = null,
    val openGamepad: (() -> PcGamepad)? = null,
) : SharingActions {
    val fileSessions = ConcurrentHashMap<SSLSocket, Files>()
    val clipboardSessions = ConcurrentHashMap<SSLSocket, Clipboard>()
    val remoteSessions = ConcurrentHashMap<SSLSocket, RemoteSession>()
    val writers = ConcurrentHashMap<SSLSocket, DataOutputStream>()
    val inputLock = Any()
    var inputOwner: SSLSocket? = null
    val webcamLock = Any()
    var webcamOwner: SSLSocket? = null
    val clipboardReceiptLock = Any()

    val control = RemotePeers(this)
    val video = VideoPeers(this)
    val clipboard = ClipboardPeers(this)
    val files = FilePeers(this)

    fun attach(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        protocol: String,
        trustedPhoneKey: String? = null,
    ) {
        writers[socket] = output
        val baseProtocol = protocol.removeSuffix(FILE_BATCH_SUFFIX)
        if (baseProtocol != PROTOCOL) files.attachFiles(socket, output, remote, protocol.endsWith(FILE_BATCH_SUFFIX))
        if (baseProtocol in CLIPBOARD_PROTOCOLS) clipboard.attachClipboard(socket, output, remote)
        if (baseProtocol in
            REMOTE_PROTOCOLS
        ) {
            control.attachRemote(socket, output, remote, baseProtocol, trustedPhoneKey)
        }
    }

    fun handle(
        socket: SSLSocket,
        command: String,
        input: DataInputStream,
        remote: DeviceIdentity,
    ): Boolean =
        fileSessions[socket]?.handle(command, input, mutableState.value.transferSender(remote)) == true ||
            clipboardSessions[socket]?.handle(command, input, mutableState.value.transferSender(remote)) == true ||
            remoteSessions[socket]?.handle(command, input) == true

    fun close(socket: SSLSocket) {
        writers.remove(socket)
        fileSessions.remove(socket)?.close()
        clipboardSessions.remove(socket)?.close()
        remoteSessions.remove(socket)?.close()
        control.refreshRemotePeers()
        clipboard.refreshClipboardState()
    }

    fun closeRemote(socket: SSLSocket) {
        remoteSessions.remove(socket)?.close()
        control.refreshRemotePeers()
    }

    fun close() {
        remoteSessions.values.forEach { it.close() }
    }

    fun reportError(message: String) {
        mutableState.update { it.withMessage(message) }
    }

    override fun approveIncomingFile(
        id: String,
        approve: Boolean,
    ) = files.approveIncomingFile(id, approve)

    override fun cancelTransfer(id: String) = files.cancelTransfer(id)

    override fun sendClipboard(
        deviceId: String,
        text: String,
    ): Boolean = clipboard.sendClipboard(deviceId, text)

    override fun dismissClipboard(id: String) = clipboard.dismissClipboard(id)

    override fun clearClipboardHistory() = clipboard.clearClipboardHistory()
}

private fun AppState.transferSender(remote: DeviceIdentity): DeviceIdentity =
    trustedDevices.firstOrNull { it.identity.id == remote.id }?.identity ?: remote
