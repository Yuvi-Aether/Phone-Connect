package application.phoneconnect.connection

import application.phoneconnect.control.PcInput
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/** Authenticated control, file transfer, and user-initiated clipboard sharing over TLS. */
class Controller(
    private val store: InstallationStore,
    private val serverContext: SSLContext? = null,
    serverFingerprint: String? = null,
    private val listenPort: Int = DEFAULT_PORT,
    private val now: () -> Long = System::currentTimeMillis,
    saveDownload: ((File, String) -> String)? = null,
    fileTransferEnabled: Boolean = true,
    clipboardEnabled: Boolean = true,
    copyReceivedClipboard: ((String) -> Unit)? = null,
    pcInput: PcInput? = null,
    remoteEnabled: Boolean = true,
    webcamEnabled: Boolean = true,
    openGamepad: (() -> PcGamepad)? = null,
    gamepadEnabled: Boolean = openGamepad != null,
) : PhoneConnectController {
    private val protocols =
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState =
        MutableStateFlow(
            PairingState(
                store.identity(),
                store.trustedDevices(),
                theme = store.theme(),
                autoCopyClipboard = store.autoCopyClipboard(),
                syncClipboardToPhone = store.syncClipboardToPhone(),
            ),
        )
    override val state = mutableState.asStateFlow()
    private val closed = AtomicBoolean(false)
    private val settings = Channel<() -> Unit>(Channel.UNLIMITED)
    private val settingsWriter = scope.launch { for (save in settings) save() }
    private val sessions = ConcurrentHashMap<String, SSLSocket>()
    private val sockets = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val workers = Semaphore(8)

    @Volatile
    private var listener: SSLServerSocket? = null

    private val features =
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
    private val pairing = Pairing(store, mutableState, scope, closed, sockets, serverFingerprint, listenPort, now)

    private val client = ClientConnection(store, mutableState, scope, closed, sessions, sockets, pairing, features)

    init {
        scope.launch {
            state.map { it.message }.distinctUntilChanged().collectLatest { message ->
                if (message != null) {
                    delay(5000)
                    mutableState.update { if (it.message == message) it.copy(message = null) else it }
                }
            }
        }
        if (serverContext != null) scope.launch { startServer() }
        scope.launch {
            while (!closed.get()) {
                delay(1000)
                listener?.takeIf { it.isBound && !it.isClosed }?.let {
                    runCatching { refreshAddresses(it.localPort) }
                }
                pairing.expireInvitation()
            }
        }
    }

    private fun startServer() {
        try {
            val server = serverContext!!.serverSocketFactory.createServerSocket() as SSLServerSocket
            listener = server
            server.reuseAddress = true
            server.receiveBufferSize = NETWORK_BUFFER_SIZE
            server.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), listenPort))
            scope.launch { pairing.startDiscovery(server.localPort) }
            if (closed.get()) {
                server.close()
                return
            }
            refreshAddresses(server.localPort)
            while (!closed.get()) {
                val socket = server.accept() as SSLSocket
                if (!workers.tryAcquire()) {
                    socket.close()
                    continue
                }
                sockets.add(socket)
                scope.launch {
                    try {
                        serve(socket)
                    } finally {
                        sockets.remove(socket)
                        socket.close()
                        workers.release()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) {
                reportError(
                    "LAN listener unavailable: ${error.message}. Check port $listenPort and restart.",
                )
            }
        }
    }

    private fun refreshAddresses(port: Int) {
        val addresses =
            NetworkInterface
                .getNetworkInterfaces()
                .toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { address ->
                    runCatching {
                        Endpoint(
                            address.hostAddress!!,
                            port,
                        ).host
                    }.getOrNull()
                }.distinct()
                .sorted()
        mutableState.update { it.copy(localAddresses = addresses) }
    }

    override fun createPairingCode(host: String) =
        pairing.createPairingCode(
            host,
            listener
                ?.takeIf {
                    it.isBound &&
                        !it.isClosed
                }?.localPort,
        )

    override fun scanPairingCode(raw: String) = pairing.scanPairingCode(raw)

    override fun findPcByCode(
        code: String,
        host: String,
    ) = pairing.findPcByCode(code, host, client.connecting)

    override fun cancelScannedDevice() = pairing.cancelScannedDevice()

    override fun confirmScannedDevice() {
        val offer = state.value.scannedOffer ?: return
        runCatching { offer.validateTime(now()) }.onFailure {
            reportError(it.message ?: "Code expired")
            return
        }
        if (client.connecting.get()) return
        mutableState.update { it.copy(scannedOffer = null) }
        client.open(offer.device, offer.endpoint, offer.certificateFingerprint, offer.token, protocols, now)
    }

    override fun approveIncomingDevice(approve: Boolean) = pairing.approveIncomingDevice(approve)

    override fun dismissPairAgain() = pairing.dismissPairAgain()

    override fun connect(deviceId: String) {
        val device =
            store.trustedDevices().find { it.identity.id == deviceId }
                ?: return reportError("This pairing is gone. Create a new pairing code on Windows.")
        val endpoint = device.endpoint ?: return reportError("Reconnect from the phone.")
        val pin = device.certificateFingerprint ?: return reportError("Pair this device again.")
        client.open(device.identity, endpoint, pin, "", protocols, now)
    }

    override fun connectToAddress(
        deviceId: String,
        host: String,
    ) {
        if (sessions.containsKey(
                deviceId,
            )
        ) {
            return reportError("Disconnect this PC before changing its network address.")
        }
        val device =
            store.trustedDevices().find { it.identity.id == deviceId }
                ?: return reportError("Pair this PC first from Devices.")
        val pin = device.certificateFingerprint ?: return reportError("Pair this PC again.")
        val endpoint =
            runCatching {
                Endpoint(
                    host.trim(),
                    device.endpoint?.port ?: DEFAULT_PORT,
                )
            }.getOrElse { return reportError("Enter the local IPv4 address shown by the Windows app.") }
        client.open(device.identity, endpoint, pin, "", protocols, now)
    }

    private suspend fun serve(socket: SSLSocket) {
        var remoteId: String? = null
        try {
            socket.configure()
            socket.startHandshake()
            val input = DataInputStream(socket.inputStream.buffered(128 * 1024))
            val output = DataOutputStream(socket.outputStream.buffered(NETWORK_BUFFER_SIZE))
            val protocol = input.readUTF()
            require(protocol in protocols) { "Unsupported connection protocol" }
            val authenticated = pairing.authenticatePhone(input, output, protocol, sessions::containsKey) ?: return
            val remote = authenticated.device
            val encodedKey = authenticated.publicKey
            // A revocation made during a reconnect handshake must not recreate trust.
            synchronized(store) {
                if (!authenticated.pairing && !pairing.trustsPhone(remote.id, encodedKey)) {
                    output.writeRevoked()
                    return
                }
                check(
                    sessions.putIfAbsent(
                        remote.id,
                        socket,
                    ) == null,
                ) { "Device already connected" }
                remoteId = remote.id
                val previous = store.trustedDevices().find { it.identity.id == remote.id }
                store.saveTrust(
                    TrustedDevice(
                        remote,
                        encodedKey,
                        null,
                        null,
                        previous?.pairedAtEpochMillis ?: now(),
                        previous?.alwaysAllowControl == true && previous.publicKey == encodedKey,
                        previous?.alwaysAllowGamepad == true && previous.publicKey == encodedKey,
                    ),
                )
                synchronized(socket) {
                    output.writeUTF("READY")
                    output.flush()
                }
            }
            pairing.refreshTrust()
            features.attach(socket, output, remote, protocol, encodedKey)
            connection(
                remote.id,
                ConnectionStatus.Connected,
                "Authenticated · Local network · TLS 1.2",
            )
            mutableState.update { it.copy(message = "Connected to ${remote.name}") }
            while (!closed.get() && !socket.isClosed) {
                val command = input.readUTF()
                if (command == "REVOKE") {
                    store.removeTrust(remote.id)
                    pairing.refreshTrust()
                    return
                }
                if (state.value.trustedDevices.none { it.identity.id == remote.id }) {
                    synchronized(socket) { output.writeRevoked() }
                    return
                }
                if (features.handle(socket, command, input, remote)) continue
                require(command == "PING")
                val name = input.readUTF()
                pairing.updateRemoteName(remote.id, name)
                synchronized(socket) {
                    output.writeUTF("PONG")
                    output.writeUTF(store.identity().name)
                    output.flush()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (remoteId != null && !closed.get() && !socket.isClosed) {
                Logger
                    .getLogger("PhoneConnect")
                    .log(Level.WARNING, "Server connection ended", error)
                reportError("Phone disconnected. Reconnect from the phone.")
            }
        } finally {
            runCatching { socket.close() }
            features.close(socket)
            remoteId?.let {
                sessions.remove(it, socket)
                connection(it, ConnectionStatus.Disconnected, "Disconnected")
            }
        }
    }

    override fun requestRemote(
        peerId: String,
        feature: RemoteFeature,
    ) = features.requestRemote(peerId, feature)

    override fun approveRemote(
        peerId: String,
        feature: RemoteFeature,
        approve: Boolean,
    ) = features.approveRemote(peerId, feature, approve)

    override fun setAlwaysAllowControl(
        peerId: String,
        allowed: Boolean,
    ) {
        if (state.value.device.platform != DevicePlatform.Windows) return
        saveSetting("Couldn't save PC control permission") {
            synchronized(store) {
                val trusted =
                    store.trustedDevices().find { it.identity.id == peerId }
                        ?: error("Device is no longer paired")
                store.saveTrust(trusted.copy(alwaysAllowControl = allowed))
                pairing.refreshTrust()
            }
            if (!allowed) stopRemote(peerId, RemoteFeature.Control)
        }
    }

    override fun setAlwaysAllowGamepad(
        peerId: String,
        allowed: Boolean,
    ) {
        if (state.value.device.platform != DevicePlatform.Windows) return
        val paired = state.value.trustedDevices.find { it.identity.id == peerId } ?: return
        val session = features.remote(peerId)
        saveSetting("Couldn't save GameMode permission") {
            synchronized(store) {
                val trusted = store.trustedDevices().find { it.identity.id == peerId }
                check(
                    trusted != null && trusted.publicKey == paired.publicKey &&
                        trusted.pairedAtEpochMillis == paired.pairedAtEpochMillis,
                ) { "Device is no longer paired" }
                store.saveTrust(trusted.copy(alwaysAllowGamepad = allowed))
                pairing.refreshTrust()
            }
            if (allowed) session?.approve(RemoteFeature.GameMode, true) else stopRemote(peerId, RemoteFeature.GameMode)
        }
    }

    override fun stopRemote(
        peerId: String,
        feature: RemoteFeature,
    ) = features.stopRemote(peerId, feature)

    override fun sendRemoteInput(
        peerId: String,
        input: RemoteInput,
    ) = features.sendRemoteInput(peerId, input)

    fun sendGamepad(
        peerId: String,
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) = features.sendGamepad(peerId, sessionId, input, suspended)

    override fun startScreen(peerId: String) = features.startScreen(peerId)

    override fun sendScreenFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) = features.sendScreenFrame(peerId, frame, sessionId)

    override fun startWebcam(peerId: String) = features.startWebcam(peerId)

    override fun sendWebcamFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) = features.sendWebcamFrame(peerId, frame, sessionId)

    override fun setWebcamCamera(frontCamera: Boolean) = features.setWebcamCamera(frontCamera)

    override fun setWebcamMirrored(mirrored: Boolean) = features.setWebcamMirrored(mirrored)

    fun setWebcamSwitchingCamera() = features.setWebcamSwitchingCamera()

    fun webcamCameraReady(
        frontCamera: Boolean,
        frameRate: Int,
    ) = features.webcamCameraReady(frontCamera, frameRate)

    override fun sendClipboard(
        deviceId: String,
        text: String,
    ): Boolean = features.sendClipboard(deviceId, text)

    override fun dismissClipboard(id: String) = features.dismissClipboard(id)

    override fun clearClipboardHistory() = features.clearClipboardHistory()

    override fun setAutoCopyClipboard(enabled: Boolean) {
        saveSetting("Couldn't save clipboard settings") {
            store.setAutoCopyClipboard(enabled)
            mutableState.update { it.copy(autoCopyClipboard = enabled) }
        }
    }

    override fun setSyncClipboardToPhone(enabled: Boolean) {
        saveSetting("Couldn't save clipboard sync settings") {
            store.setSyncClipboardToPhone(enabled)
            mutableState.update { it.copy(syncClipboardToPhone = enabled) }
        }
    }

    fun sendFile(
        deviceId: String,
        name: String,
        size: Long,
        open: () -> InputStream,
    ) = features.sendFile(deviceId, name, size, open)

    fun sendFiles(deviceId: String, files: List<SelectedFile>) = features.sendFiles(deviceId, files)

    override fun approveIncomingFile(
        id: String,
        approve: Boolean,
    ) = features.approveIncomingFile(id, approve)

    override fun cancelTransfer(id: String) = features.cancelTransfer(id)

    private fun connection(
        id: String,
        status: ConnectionStatus,
        detail: String,
    ) {
        mutableState.update { state ->
            state.copy(
                connections =
                    state.connections.filterNot { it.deviceId == id } +
                        ConnectionState(
                            id,
                            status,
                            detail = detail,
                        ),
            )
        }
    }

    override fun disconnect(deviceId: String) {
        val socket = sessions.remove(deviceId)
        socket?.let(features::closeRemote)
        connection(deviceId, ConnectionStatus.Disconnected, "Disconnected")
        mutableState.update { it.copy(message = "Disconnected") }
        // Conscrypt sends TLS close_notify during close(), so teardown is network I/O too.
        if (socket != null) scope.launch { runCatching { socket.close() } }
    }

    override fun revoke(deviceId: String) {
        scope.launch {
            runCatching {
                store.removeTrust(deviceId)
                pairing.refreshTrust()
                sessions[deviceId]?.let { socket ->
                    features.closeRemote(socket)
                    runCatching {
                        synchronized(socket) {
                            DataOutputStream(socket.outputStream).apply {
                                writeUTF(if (serverContext == null) "REVOKE" else PAIRING_REVOKED)
                                flush()
                            }
                        }
                    }
                }
                disconnect(deviceId)
                mutableState.update {
                    it.copy(message = "Pairing revoked. To reconnect, create a new pairing code on Windows.")
                }
            }.onFailure { reportError("Cannot revoke pairing: ${it.message}") }
        }
    }

    override fun rename(name: String) {
        saveSetting("Couldn't save device name") {
            pairing.renameDevice(name)
        }
    }

    override fun setTheme(theme: ThemePreference) {
        saveSetting("Cannot save appearance") {
            store.setTheme(theme)
            mutableState.update { it.copy(theme = theme) }
        }
    }

    private fun saveSetting(
        failure: String,
        save: () -> Unit,
    ) {
        if (closed.get()) return
        settings.trySend {
            try {
                save()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportError("$failure: ${error.message}")
            }
        }
    }

    override fun reportError(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        settings.close()
        pairing.cancelInvitation()
        features.close()
        scope.launch {
            runCatching { listener?.close() }
            pairing.closeDiscovery()
            sockets.forEach { runCatching { it.close() } }
            settingsWriter.join()
            scope.cancel()
        }
    }

    companion object {
        const val DEFAULT_PORT = 47589
    }
}
