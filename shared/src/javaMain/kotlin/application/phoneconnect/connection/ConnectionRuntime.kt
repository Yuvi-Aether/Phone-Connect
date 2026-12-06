package application.phoneconnect.connection

import application.phoneconnect.connection.Controller.Companion.DEFAULT_PORT
import application.phoneconnect.connection.pairing.Pairing
import application.phoneconnect.connection.peers.PeerSessions
import application.phoneconnect.connection.settings.ConnectionSettings
import application.phoneconnect.connection.transport.CLIPBOARD_PROTOCOL
import application.phoneconnect.connection.transport.CONTROL_PROTOCOL
import application.phoneconnect.connection.transport.ClientConnection
import application.phoneconnect.connection.transport.ConnectionServer
import application.phoneconnect.connection.transport.FILE_BATCH_SUFFIX
import application.phoneconnect.connection.transport.FILE_PROTOCOL
import application.phoneconnect.connection.transport.GAMEPAD_PROTOCOLS
import application.phoneconnect.connection.transport.PAIRING_REVOKED
import application.phoneconnect.connection.transport.PROTOCOL
import application.phoneconnect.connection.transport.WEBCAM_PROTOCOL
import application.phoneconnect.control.PcInput
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.time.Duration.Companion.milliseconds

internal class ConnectionRuntime(
    val store: InstallationStore,
    val serverContext: SSLContext? = null,
    val serverFingerprint: String? = null,
    val listenPort: Int = DEFAULT_PORT,
    val now: () -> Long = System::currentTimeMillis,
    saveDownload: ((File, String) -> String)? = null,
    fileTransferEnabled: Boolean = true,
    clipboardEnabled: Boolean = true,
    copyReceivedClipboard: ((String) -> Unit)? = null,
    pcInput: PcInput? = null,
    remoteEnabled: Boolean = true,
    webcamEnabled: Boolean = true,
    openGamepad: (() -> PcGamepad)? = null,
    gamepadEnabled: Boolean = openGamepad != null,
) {
    val protocols =
        buildList {
            add(PROTOCOL)
            if (!fileTransferEnabled) return@buildList
            add(FILE_PROTOCOL)
            if (!clipboardEnabled) return@buildList
            add(CLIPBOARD_PROTOCOL)
            if (!remoteEnabled) return@buildList
            add(CONTROL_PROTOCOL)
            if (!webcamEnabled) return@buildList
            add(WEBCAM_PROTOCOL)
            if (gamepadEnabled) addAll(GAMEPAD_PROTOCOLS)
        }.flatMap { if (it == PROTOCOL) listOf(it) else listOf(it, it + FILE_BATCH_SUFFIX) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val mutableState =
        MutableStateFlow(
            AppState(
                store.identity(),
                store.trustedDevices(),
                theme = store.theme,
                autoCopyClipboard = store.autoCopyClipboard,
                syncClipboardToPhone = store.syncClipboardToPhone,
            ),
        )
    val state = mutableState.asStateFlow()
    val closed = AtomicBoolean(false)
    val sessions = ConcurrentHashMap<String, SSLSocket>()
    val sockets: MutableSet<SSLSocket> = ConcurrentHashMap.newKeySet()

    val features =
        PeerSessions(
            store,
            mutableState,
            scope,
            sessions,
            saveDownload,
            copyReceivedClipboard,
            pcInput,
            openGamepad,
        )
    val pairing = Pairing(this)

    val client = ClientConnection(store, mutableState, scope, closed, sessions, sockets, pairing, features)

    val settings = ConnectionSettings(store, mutableState, scope, closed, pairing, features)
    val server = ConnectionServer(this)

    init {
        scope.launch {
            state.map { it.messageRevision to it.message }.distinctUntilChanged().collectLatest { (revision, message) ->
                if (message != null) {
                    delay(MESSAGE_DURATION_MILLIS.milliseconds)
                    mutableState.update {
                        if (it.messageRevision == revision && it.message == message) it.withMessage(null) else it
                    }
                }
            }
        }
        if (serverContext != null) scope.launch { server.startServer() }
        scope.launch {
            while (!closed.get()) {
                delay(ADDRESS_REFRESH_MILLIS)
                server.listener?.takeIf { it.isBound && !it.isClosed }?.let {
                    runCatching { server.refreshAddresses(it.localPort) }
                }
                pairing.invitations.expireInvitation()
            }
        }
    }

    fun disconnect(deviceId: String) {
        detachDevice(deviceId) { socket ->
            // Conscrypt sends TLS close_notify during close(), so teardown is network I/O too.
            scope.launch { runCatching { socket.close() } }
        }
    }

    private fun detachDevice(
        deviceId: String,
        closeSocket: (SSLSocket) -> Unit,
    ) {
        val socket =
            synchronized(sessions) {
                sessions.remove(deviceId).also {
                    mutableState.update { state ->
                        state
                            .withConnection(deviceId, ConnectionStatus.Disconnected, "Disconnected")
                            .withMessage("Disconnected")
                    }
                }
            }
        if (socket != null) {
            features.closeRemote(socket)
            closeSocket(socket)
        }
    }

    fun revoke(deviceId: String) {
        scope.launch {
            runCatching {
                store.removeTrust(deviceId)
                pairing.trusted.refreshTrust()
                detachDevice(deviceId, ::closeRevokedSocket)
                mutableState.update {
                    it.withMessage("Pairing revoked. To reconnect, create a new pairing code on Windows.")
                }
            }.onFailure { reportError("Cannot revoke pairing: ${it.message}") }
        }
    }

    private fun closeRevokedSocket(socket: SSLSocket) {
        val deadline =
            scope.launch {
                delay(REVOCATION_GRACE_MILLIS)
                runCatching { socket.close() }
            }
        scope.launch {
            try {
                runCatching { notifyRevoked(socket) }
            } finally {
                runCatching { socket.close() }
                deadline.cancel()
            }
        }
    }

    private fun notifyRevoked(socket: SSLSocket) {
        synchronized(socket) {
            if (!socket.isClosed) {
                features.writers[socket]?.let { output ->
                    output.writeUTF(if (serverContext == null) "REVOKE" else PAIRING_REVOKED)
                    output.flush()
                }
            }
        }
    }

    fun reportError(message: String) {
        mutableState.update { it.withMessage(message) }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        settings.close()
        pairing.invitations.cancelInvitation()
        features.close()
        scope.launch {
            runCatching { server.listener?.close() }
            pairing.search.closeDiscovery()
            sockets.forEach { runCatching { it.close() } }
            settings.writer.join()
            scope.cancel()
        }
    }

    private companion object {
        const val MESSAGE_DURATION_MILLIS = 5000L
        const val ADDRESS_REFRESH_MILLIS = 1000L
        const val REVOCATION_GRACE_MILLIS = 1000L
    }
}
