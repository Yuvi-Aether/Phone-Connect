package application.phoneconnect.connection

import application.phoneconnect.control.PcInput
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.transport.RemoteSession
import application.phoneconnect.clipboard.CLIPBOARD_HISTORY_LIMIT
import application.phoneconnect.clipboard.transport.Clipboard
import application.phoneconnect.files.transport.Files
import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.PhoneConnectController
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.pairing.isShortPairingCode
import application.phoneconnect.pairing.normalizePairingCode
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.publicKey
import application.phoneconnect.security.randomToken
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.EOFException
import java.net.ConnectException
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.io.encoding.Base64

private class PairingNoLongerTrusted : Exception()
private class LegacyProtocolRequired : Exception()

/** Authenticated control, file transfer, and user-initiated clipboard sharing over TLS. */
class Controller(
    private val store: InstallationStore,
    private val serverContext: SSLContext? = null,
    private val serverFingerprint: String? = null,
    private val listenPort: Int = DEFAULT_PORT,
    private val now: () -> Long = System::currentTimeMillis,
    private val saveDownload: ((File, String) -> String)? = null,
    private val fileTransferEnabled: Boolean = true,
    private val clipboardEnabled: Boolean = true,
    private val copyReceivedClipboard: ((String) -> Unit)? = null,
    private val pcInput: PcInput? = null,
    private val remoteEnabled: Boolean = true,
    private val webcamEnabled: Boolean = true,
) : PhoneConnectController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(PairingState(store.identity(), store.trustedDevices(),
        theme = store.theme(), autoCopyClipboard = store.autoCopyClipboard(),
        syncClipboardToPhone = store.syncClipboardToPhone()))
    override val state = mutableState.asStateFlow()
    private val closed = AtomicBoolean(false)
    private val connecting = AtomicBoolean(false)
    private val findingPc = AtomicBoolean(false)
    private val creatingInvitation = AtomicBoolean(false)
    private val settings = Channel<() -> Unit>(Channel.UNLIMITED)
    private val settingsWriter = scope.launch { for (save in settings) save() }
    private val sessions = ConcurrentHashMap<String, SSLSocket>()
    private val fileSessions = ConcurrentHashMap<SSLSocket, Files>()
    private val clipboardSessions = ConcurrentHashMap<SSLSocket, Clipboard>()
    private val remoteSessions = ConcurrentHashMap<SSLSocket, RemoteSession>()
    private val inputLock = Any()
    private var inputOwner: SSLSocket? = null
    private val webcamLock = Any()
    private var webcamOwner: SSLSocket? = null
    private val sockets = ConcurrentHashMap.newKeySet<SSLSocket>()
    private val workers = Semaphore(8)
    private val invitationLock = Any()
    private val clipboardReceiptLock = Any()
    private var invitation: ManualInvitation? = null
    private var approval: CompletableDeferred<Boolean>? = null
    @Volatile private var listener: SSLServerSocket? = null
    @Volatile private var discoverySocket: DatagramSocket? = null

    init {
        if (serverContext != null) scope.launch { startServer() }
        scope.launch {
            while (!closed.get()) {
                delay(1000)
                listener?.takeIf { it.isBound && !it.isClosed }?.let {
                    runCatching { refreshAddresses(it.localPort) }
                }
                synchronized(invitationLock) {
                    if (invitation?.let { it.payload.expiresAtEpochMillis <= now() } == true) {
                        invitation = null
                        mutableState.update {
                            it.copy(offer = null, manualCode = null, message = "Pairing code expired. Create a new code.")
                        }
                    }
                }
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
            scope.launch { startDiscovery(server.localPort) }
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
            if (!closed.get()) reportError("LAN listener unavailable: ${error.message}. Check port $listenPort and restart.")
        }
    }

    private fun refreshAddresses(port: Int) {
        val addresses = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>()
            .mapNotNull { address -> runCatching { Endpoint(address.hostAddress!!, port).host }.getOrNull() }
            .distinct().sorted()
        mutableState.update { it.copy(localAddresses = addresses) }
    }

    private fun startDiscovery(port: Int) {
        try {
            DatagramSocket(InetSocketAddress("0.0.0.0", port)).use { socket ->
                discoverySocket = socket
                if (closed.get()) return
                servePairingDiscovery(socket) {
                    synchronized(invitationLock) { invitation?.payload?.expiresAtEpochMillis?.let { it > now() } == true }
                }
            }
        } catch (_: java.io.IOException) {
            // QR and direct address entry remain available if discovery is blocked.
        }
    }

    override fun createPairingCode(host: String) {
        runCatching {
            val server = listener?.takeIf { it.isBound && !it.isClosed } ?: error("LAN listener is not ready")
            val offer = PairingPayload(state.value.device, Endpoint(host, server.localPort),
                requireNotNull(serverFingerprint), randomToken(), now() + PairingPayload.MAX_LIFETIME_MILLIS)
            if (!creatingInvitation.compareAndSet(false, true)) return
            // Build the code key off the UI thread, then publish the QR and code together.
            scope.launch {
                try {
                    val manual = ManualInvitation(offer)
                    synchronized(invitationLock) {
                        if (closed.get() || store.identity() != offer.device) return@launch
                        check(approval == null) { "Approve or reject the pending request first" }
                        invitation = manual
                        mutableState.update { it.copy(offer = offer, manualCode = manual.code, message = null) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    reportError(error.message ?: "Cannot create pairing code")
                } finally {
                    creatingInvitation.set(false)
                }
            }
        }.onFailure { reportError(it.message ?: "Cannot create pairing code") }
    }

    override fun scanPairingCode(raw: String) {
        runCatching { PairingPayload.parse(raw.trim(), now()) }
            .onSuccess { offer -> mutableState.update { it.copy(scannedOffer = offer, message = null) } }
            .onFailure { reportError(it.message ?: "Invalid pairing code") }
    }

    override fun findPcByCode(code: String, host: String) {
        val normalizedCode = normalizePairingCode(code)
        if (!isShortPairingCode(normalizedCode)) return reportError("Enter the 12 characters shown on the PC.")
        val address = host.trim()
        val endpoint = if (address.isEmpty()) null else runCatching { Endpoint(address, listenPort) }
            .getOrElse { return reportError("Enter the local IPv4 address shown on the PC.") }
        if (closed.get() || connecting.get() || !findingPc.compareAndSet(false, true)) return
        mutableState.update { it.copy(findingPc = true, message = null, scannedOffer = null) }
        scope.launch {
            try {
                val candidates = endpoint?.let(::listOf) ?: findPairingEndpoints(listenPort)
                check(candidates.isNotEmpty()) { "No PC found. Check the local network or enter the PC address." }
                val offer = candidates.firstNotNullOfOrNull { candidate ->
                    if (closed.get()) return@launch
                    runCatching {
                        lookupPairingOffer(candidate, normalizedCode, now) { socket, opened ->
                            if (opened) {
                                sockets.add(socket)
                                if (closed.get()) socket.close()
                            } else sockets.remove(socket)
                        }
                    }.getOrNull()
                }
                checkNotNull(offer) { "No PC matched that code. Check the code and PC address, or create a fresh code." }
                mutableState.update { it.copy(scannedOffer = offer) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!closed.get()) reportError(error.message ?: "Cannot find the PC.")
            } finally {
                findingPc.set(false)
                mutableState.update { it.copy(findingPc = false) }
            }
        }
    }

    override fun cancelScannedDevice() { mutableState.update { it.copy(scannedOffer = null) } }

    override fun confirmScannedDevice() {
        val offer = state.value.scannedOffer ?: return
        runCatching { offer.validateTime(now()) }.onFailure {
            reportError(it.message ?: "Code expired")
            return
        }
        if (connecting.get()) return
        mutableState.update { it.copy(scannedOffer = null) }
        openConnection(offer.device, offer.endpoint, offer.certificateFingerprint, offer.token)
    }

    override fun approveIncomingDevice(approve: Boolean) {
        synchronized(invitationLock) { approval?.complete(approve) }
    }

    override fun dismissPairAgain() {
        mutableState.update { it.copy(pairAgainDevice = null) }
    }

    override fun connect(deviceId: String) {
        val device = store.trustedDevices().find { it.identity.id == deviceId }
            ?: return reportError("This pairing is gone. Create a new pairing code on Windows.")
        val endpoint = device.endpoint ?: return reportError("Reconnect from the phone.")
        val pin = device.certificateFingerprint ?: return reportError("Pair this device again.")
        openConnection(device.identity, endpoint, pin, "")
    }

    override fun connectToAddress(deviceId: String, host: String) {
        if (sessions.containsKey(deviceId)) return reportError("Disconnect this PC before changing its network address.")
        val device = store.trustedDevices().find { it.identity.id == deviceId }
            ?: return reportError("Pair this PC first from Devices.")
        val pin = device.certificateFingerprint ?: return reportError("Pair this PC again.")
        val endpoint = runCatching { Endpoint(host.trim(), device.endpoint?.port ?: DEFAULT_PORT) }
            .getOrElse { return reportError("Enter the local IPv4 address shown by the Windows app.") }
        openConnection(device.identity, endpoint, pin, "")
    }

    private fun openConnection(
        expected: DeviceIdentity, endpoint: Endpoint, pin: String, token: String,
        protocol: String = when {
            webcamEnabled && remoteEnabled && fileTransferEnabled && clipboardEnabled -> WEBCAM_PROTOCOL
            remoteEnabled && fileTransferEnabled && clipboardEnabled -> CONTROL_PROTOCOL
            fileTransferEnabled && clipboardEnabled -> CLIPBOARD_PROTOCOL
            fileTransferEnabled -> FILE_PROTOCOL
            else -> PROTOCOL
        },
    ) {
        if (closed.get() || !connecting.compareAndSet(false, true)) return
        if (sessions.containsKey(expected.id)) {
            connecting.set(false)
            return
        }
        mutableState.update { it.copy(busy = true, message = null) }
        connection(expected.id, ConnectionStatus.Connecting, "Connecting over the local network…")
        scope.launch {
            var socket: SSLSocket? = null
            var retryLegacy = false
            try {
                socket = pinnedContext(pin).socketFactory.createSocket() as SSLSocket
                sockets.add(socket)
                socket.configure()
                socket.connect(InetSocketAddress(endpoint.host, endpoint.port), 8000)
                socket.startHandshake()
                val input = DataInputStream(socket.inputStream.buffered(128 * 1024))
                val output = DataOutputStream(socket.outputStream.buffered(NETWORK_BUFFER_SIZE))
                val local = store.identity()
                val mode = if (token.isEmpty()) "CONNECT" else "PAIR"
                output.writeUTF(protocol)
                output.writeUTF(mode)
                output.writeDevice(local)
                output.writeUTF(Base64.Default.encode(store.keys.public.encoded))
                output.writeUTF(token)
                output.flush()
                val greeting = try {
                    input.readUTF()
                } catch (error: EOFException) {
                    if (protocol != PROTOCOL) throw LegacyProtocolRequired()
                    throw error
                }
                check(greeting == "CHALLENGE") { "PC refused this connection. Pair again." }
                val challenge = input.readBlock(32)
                output.writeBlock(sign(store.keys, proofData(mode, local, token, challenge, protocol)))
                output.flush()
                // Desktop consent can take longer than normal network traffic.
                socket.soTimeout = 65_000
                val response = input.readUTF()
                if (response == PAIRING_REVOKED && token.isEmpty()) throw PairingNoLongerTrusted()
                check(response == "ACCEPT") { "Pairing was rejected, expired, or revoked. Create a new code." }
                val remote = input.readDevice()
                check(remote.id == expected.id && remote.platform == DevicePlatform.Windows) { "Unexpected PC identity" }
                output.writeUTF("ACK")
                output.flush()
                val ready = input.readUTF()
                if (ready == PAIRING_REVOKED && token.isEmpty()) throw PairingNoLongerTrusted()
                check(ready == "READY") { "PC could not save pairing" }
                socket.soTimeout = IO_TIMEOUT_MILLIS
                val certificate = socket.session.peerCertificates.first() as java.security.cert.X509Certificate
                synchronized(store) {
                    val previous = store.trustedDevices().find { it.identity.id == remote.id }
                    // A local revoke during a reconnect must never restore trust.
                    if (token.isEmpty() && previous?.certificateFingerprint != pin) return@launch
                    store.saveTrust(TrustedDevice(remote, Base64.Default.encode(certificate.publicKey.encoded), pin,
                        endpoint, previous?.pairedAtEpochMillis ?: now()))
                    sessions[remote.id] = socket
                }
                refreshTrust()
                val files = if (protocol != PROTOCOL) attachFiles(socket, output, remote) else null
                val clipboard = if (protocol in listOf(CLIPBOARD_PROTOCOL, CONTROL_PROTOCOL, WEBCAM_PROTOCOL)) attachClipboard(socket, output, remote) else null
                val remoteSession = if (protocol == CONTROL_PROTOCOL || protocol == WEBCAM_PROTOCOL)
                    attachRemote(socket, output, remote, protocol == WEBCAM_PROTOCOL) else null
                connection(remote.id, ConnectionStatus.Connected, "Authenticated · Local network · TLS 1.2")
                mutableState.update { it.copy(busy = false, message = "Connected to ${remote.name}") }
                connecting.set(false)
                coroutineScope {
                    // Read continuously so a PC revocation is processed even between heartbeats.
                    val heartbeat = launch {
                        try {
                            delay(3000)
                            while (!closed.get() && !socket.isClosed) {
                                synchronized(socket) {
                                    output.writeUTF("PING")
                                    output.writeUTF(store.identity().name)
                                    output.flush()
                                }
                                delay(3000)
                            }
                        } catch (error: Exception) {
                            socket.close()
                            throw error
                        }
                    }
                    try {
                        while (!closed.get() && !socket.isClosed) {
                            val reply = input.readUTF()
                            if (reply == PAIRING_REVOKED) throw PairingNoLongerTrusted()
                            if (files?.handle(reply, input, transferSender(remote)) == true) continue
                            if (clipboard?.handle(reply, input, transferSender(remote)) == true) continue
                            if (remoteSession?.handle(reply, input) == true) continue
                            check(reply == "PONG") { "Invalid connection response" }
                            updateRemoteName(remote.id, input.readUTF())
                        }
                    } finally { heartbeat.cancel() }
                }
            } catch (_: LegacyProtocolRequired) {
                retryLegacy = true
            } catch (_: PairingNoLongerTrusted) {
                if (!closed.get()) {
                    synchronized(store) {
                        val saved = store.trustedDevices().find { it.identity.id == expected.id }
                        if (saved?.certificateFingerprint == pin) {
                            store.removeTrust(expected.id)
                            mutableState.update {
                                it.copy(trustedDevices = store.trustedDevices(), pairAgainDevice = saved.identity)
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!closed.get() && socket?.isClosed != true) {
                    Logger.getLogger("PhoneConnect").log(Level.WARNING, "Client connection ended", error)
                    val message = when {
                        error is ConnectException || error is SocketTimeoutException ->
                            "Couldn't reach ${expected.name}. Open Phone Connect on the PC and check the local network connection."
                        token.isNotEmpty() ->
                            "Pairing failed: ${error.message ?: "PC unavailable"}. Check the local network and try a new code."
                        else ->
                            "Couldn't connect to ${expected.name}. If the pairing was revoked, create a new pairing code on Windows."
                    }
                    reportError(message)
                }
            } finally {
                socket?.let {
                    sessions.remove(expected.id, it)
                    sockets.remove(it)
                    runCatching { it.close() }
                    fileSessions.remove(it)?.close()
                    clipboardSessions.remove(it)?.close()
                    remoteSessions.remove(it)?.close()
                    refreshRemotePeers()
                    refreshClipboardState()
                }
                connecting.set(false)
                if (retryLegacy && !closed.get()) {
                    val fallback = when (protocol) {
                        WEBCAM_PROTOCOL -> CONTROL_PROTOCOL
                        CONTROL_PROTOCOL -> CLIPBOARD_PROTOCOL
                        CLIPBOARD_PROTOCOL -> FILE_PROTOCOL
                        else -> PROTOCOL
                    }
                    openConnection(expected, endpoint, pin, token, fallback)
                } else {
                    mutableState.update { it.copy(busy = false) }
                    connection(expected.id, ConnectionStatus.Disconnected, "Disconnected")
                }
            }
        }
    }

    private suspend fun serve(socket: SSLSocket) {
        var remoteId: String? = null
        try {
            socket.configure()
            socket.startHandshake()
            val input = DataInputStream(socket.inputStream.buffered(128 * 1024))
            val output = DataOutputStream(socket.outputStream.buffered(NETWORK_BUFFER_SIZE))
            val protocol = input.readUTF()
            require(protocol == PROTOCOL || (fileTransferEnabled && protocol == FILE_PROTOCOL) ||
                (fileTransferEnabled && clipboardEnabled && protocol == CLIPBOARD_PROTOCOL) ||
                (remoteEnabled && fileTransferEnabled && clipboardEnabled && protocol == CONTROL_PROTOCOL) ||
                (webcamEnabled && remoteEnabled && fileTransferEnabled && clipboardEnabled && protocol == WEBCAM_PROTOCOL)) {
                "Unsupported connection protocol"
            }
            val mode = input.readUTF()
            if (mode == LOOKUP_PAIRING_CODE) {
                val manual = synchronized(invitationLock) {
                    invitation?.takeIf { it.payload.expiresAtEpochMillis > now() }
                } ?: return
                if (!manual.proveToPhone(input, output)) return
                synchronized(invitationLock) {
                    if (invitation !== manual || manual.payload.expiresAtEpochMillis <= now()) return
                    output.writeUTF(manual.payload.encode())
                    output.flush()
                }
                return
            }
            require(mode == "PAIR" || mode == "CONNECT")
            val remote = input.readDevice()
            require(remote.platform == DevicePlatform.Android)
            val encodedKey = input.readUTF()
            require(encodedKey.length in 1..4096)
            val key = publicKey(encodedKey)
            require((key as java.security.interfaces.RSAPublicKey).modulus.bitLength() in 2048..4096)
            val token = input.readUTF()
            require(token.length <= 64)
            if (mode == "CONNECT") require(token.isEmpty())
            else synchronized(invitationLock) { validateInvitation(token) }
            val challenge = ByteArray(32).also(SecureRandom()::nextBytes)
            output.writeUTF("CHALLENGE")
            output.writeBlock(challenge)
            output.flush()
            val proof = input.readBlock(512)
            check(Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(proofData(mode, remote, token, challenge, protocol))
                verify(proof)
            }) { "Device authentication failed" }
            if (mode == "CONNECT" && !trustsPhone(remote.id, encodedKey)) {
                output.writeRevoked()
                return
            }
            if (mode == "PAIR") {
                val decision = synchronized(invitationLock) {
                    validateInvitation(token)
                    check(approval == null) { "Another pairing request is pending" }
                    invitation = null // Consume once, before waiting for consent.
                    CompletableDeferred<Boolean>().also {
                        approval = it
                        mutableState.update { state -> state.copy(offer = null, manualCode = null, incomingDevice = remote) }
                    }
                }
                val accepted = try { withTimeout(60_000) { decision.await() } } finally {
                    synchronized(invitationLock) {
                        approval = null
                        mutableState.update { it.copy(incomingDevice = null) }
                    }
                }
                if (!accepted) {
                    output.writeUTF("REJECT")
                    output.flush()
                    return
                }
            }
            check(!sessions.containsKey(remote.id)) { "Device already connected" }
            output.writeUTF("ACCEPT")
            output.writeDevice(store.identity())
            output.flush()
            check(input.readUTF() == "ACK")
            // A revocation made during a reconnect handshake must not recreate trust.
            synchronized(store) {
                if (mode == "CONNECT" && !trustsPhone(remote.id, encodedKey)) {
                    output.writeRevoked()
                    return
                }
                check(sessions.putIfAbsent(remote.id, socket) == null) { "Device already connected" }
                remoteId = remote.id
                val previous = store.trustedDevices().find { it.identity.id == remote.id }
                store.saveTrust(TrustedDevice(remote, encodedKey, null, null, previous?.pairedAtEpochMillis ?: now(),
                    previous?.alwaysAllowControl == true && previous.publicKey == encodedKey))
                synchronized(socket) {
                    output.writeUTF("READY")
                    output.flush()
                }
            }
            refreshTrust()
            val files = if (protocol != PROTOCOL) attachFiles(socket, output, remote) else null
            val clipboard = if (protocol in listOf(CLIPBOARD_PROTOCOL, CONTROL_PROTOCOL, WEBCAM_PROTOCOL)) attachClipboard(socket, output, remote) else null
            val remoteSession = if (protocol == CONTROL_PROTOCOL || protocol == WEBCAM_PROTOCOL)
                attachRemote(socket, output, remote, protocol == WEBCAM_PROTOCOL) else null
            connection(remote.id, ConnectionStatus.Connected, "Authenticated · Local network · TLS 1.2")
            mutableState.update { it.copy(message = "Connected to ${remote.name}") }
            while (!closed.get() && !socket.isClosed) {
                val command = input.readUTF()
                if (command == "REVOKE") {
                    store.removeTrust(remote.id)
                    refreshTrust()
                    return
                }
                if (state.value.trustedDevices.none { it.identity.id == remote.id }) {
                    synchronized(socket) { output.writeRevoked() }
                    return
                }
                if (files?.handle(command, input, transferSender(remote)) == true) continue
                if (clipboard?.handle(command, input, transferSender(remote)) == true) continue
                if (remoteSession?.handle(command, input) == true) continue
                require(command == "PING")
                val name = input.readUTF()
                updateRemoteName(remote.id, name)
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
                Logger.getLogger("PhoneConnect").log(Level.WARNING, "Server connection ended", error)
                reportError("Phone disconnected. Reconnect from the phone.")
            }
        } finally {
            runCatching { socket.close() }
            fileSessions.remove(socket)?.close()
            clipboardSessions.remove(socket)?.close()
            remoteSessions.remove(socket)?.close()
            refreshRemotePeers()
            refreshClipboardState()
            remoteId?.let {
                sessions.remove(it, socket)
                connection(it, ConnectionStatus.Disconnected, "Disconnected")
            }
        }
    }

    private fun transferSender(remote: DeviceIdentity): DeviceIdentity =
        state.value.trustedDevices.firstOrNull { it.identity.id == remote.id }?.identity ?: remote

    private fun attachRemote(socket: SSLSocket, output: DataOutputStream, remote: DeviceIdentity, webcam: Boolean): RemoteSession {
        val session = RemoteSession(remote.id, store.identity().platform, socket, output, scope,
            { feature, next ->
                mutableState.update { state ->
                    state.copy(
                        remoteSessions = state.remoteSessions.filterNot { it.peerId == remote.id && it.feature == feature } +
                            listOfNotNull(next),
                        screenFrames = if (feature == RemoteFeature.Screen && next == null)
                            state.screenFrames - remote.id else state.screenFrames,
                        webcamFrames = if (feature == RemoteFeature.Webcam && next == null)
                            state.webcamFrames - remote.id else state.webcamFrames,
                        webcamSwitchingCamera = if (feature == RemoteFeature.Webcam && next == null)
                            false else state.webcamSwitchingCamera,
                    )
                }
            },
            { feature, bytes -> mutableState.update {
                if (feature == RemoteFeature.Webcam) it.copy(webcamFrames = it.webcamFrames + (remote.id to bytes))
                else it.copy(screenFrames = it.screenFrames + (remote.id to bytes))
            } },
            { store.trustedDevices().any { it.identity.id == remote.id && it.alwaysAllowControl } },
            {
                synchronized(inputLock) {
                    if (pcInput == null || (inputOwner != null && inputOwner !== socket)) false
                    else {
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
            webcam,
            { synchronized(webcamLock) {
                if (webcamOwner != null && webcamOwner !== socket) false
                else { webcamOwner = socket; true }
            } },
            { synchronized(webcamLock) { if (webcamOwner === socket) webcamOwner = null } },
        )
        remoteSessions[socket] = session
        refreshRemotePeers()
        return session
    }

    private fun refreshRemotePeers() {
        mutableState.update { state ->
            state.copy(remotePeers = sessions.filterValues { remoteSessions.containsKey(it) }.keys.toSet(),
                webcamPeers = sessions.filterValues { remoteSessions[it]?.webcamEnabled == true }.keys.toSet())
        }
    }

    private fun remote(peerId: String): RemoteSession? = sessions[peerId]?.let(remoteSessions::get)

    override fun requestRemote(peerId: String, feature: RemoteFeature) {
        remote(peerId)?.request(feature) ?: reportError("Connect and update both apps to use Control.")
    }

    override fun approveRemote(peerId: String, feature: RemoteFeature, approve: Boolean) {
        remote(peerId)?.approve(feature, approve)
    }

    override fun setAlwaysAllowControl(peerId: String, allowed: Boolean) {
        if (state.value.device.platform != DevicePlatform.Windows) return
        saveSetting("Couldn't save PC control permission") {
            synchronized(store) {
                val trusted = store.trustedDevices().find { it.identity.id == peerId } ?: error("Device is no longer paired")
                store.saveTrust(trusted.copy(alwaysAllowControl = allowed))
                refreshTrust()
            }
            if (!allowed) stopRemote(peerId, RemoteFeature.Control)
        }
    }

    override fun stopRemote(peerId: String, feature: RemoteFeature) {
        remote(peerId)?.stop(feature)
    }

    override fun sendRemoteInput(peerId: String, input: RemoteInput) { remote(peerId)?.sendInput(input) }
    override fun startScreen(peerId: String) { remote(peerId)?.startScreen() }
    override fun sendScreenFrame(peerId: String, frame: ByteArray, sessionId: String) {
        remote(peerId)?.sendFrame(frame, sessionId)
    }
    override fun startWebcam(peerId: String) { remote(peerId)?.startWebcam() }
    override fun sendWebcamFrame(peerId: String, frame: ByteArray, sessionId: String) {
        remote(peerId)?.sendWebcamFrame(frame, sessionId)
    }

    override fun setWebcamCamera(frontCamera: Boolean) {
        if (state.value.device.platform != DevicePlatform.Android) return
        mutableState.update { state -> state.copy(webcamFrontCamera = frontCamera,
            webcamSwitchingCamera = state.webcamSwitchingCamera || (state.webcamFrontCamera != frontCamera &&
                state.remoteSessions.any { it.feature == RemoteFeature.Webcam && it.phase == RemotePhase.Active })) }
    }

    override fun setWebcamMirrored(mirrored: Boolean) {
        if (state.value.device.platform == DevicePlatform.Android)
            mutableState.update { it.copy(webcamMirrored = mirrored) }
    }

    fun setWebcamSwitchingCamera() {
        mutableState.update { it.copy(webcamSwitchingCamera = true) }
    }

    fun webcamCameraReady(frontCamera: Boolean, frameRate: Int) {
        require(frameRate == 30 || frameRate == 60) { "Unsupported camera frame rate" }
        mutableState.update { if (it.webcamFrontCamera == frontCamera)
            it.copy(webcamFrameRate = frameRate, webcamSwitchingCamera = false) else it }
    }

    private fun attachClipboard(socket: SSLSocket, output: DataOutputStream, remote: DeviceIdentity): Clipboard {
        val clipboard = Clipboard(socket, output, scope, remote, { received ->
            // Serialize receipts across peers so the clipboard matches the newest history item.
            synchronized(clipboardReceiptLock) {
                mutableState.update { state ->
                    state.copy(clipboardHistory = (listOf(received) +
                        state.clipboardHistory.filterNot { it.id == received.id }).take(CLIPBOARD_HISTORY_LIMIT))
                }
                if (state.value.autoCopyClipboard && copyReceivedClipboard != null) {
                    try {
                        copyReceivedClipboard.invoke(received.text)
                        reportError("Clipboard from ${received.sender.name} is ready to paste.")
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        reportError("Received clipboard text. Automatic copy failed; use Copy in clipboard history.")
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
            val active = sessions.mapNotNull { (id, socket) -> clipboardSessions[socket]?.let { id to it } }
            state.copy(
                clipboardPeers = active.map { (id, _) -> id }.toSet(),
                clipboardSending = active.filter { (_, clipboard) -> clipboard.isSending }.map { (id, _) -> id }.toSet(),
            )
        }
    }

    override fun sendClipboard(deviceId: String, text: String): Boolean {
        val clipboard = sessions[deviceId]?.let(clipboardSessions::get)
        if (clipboard == null) reportError(if (sessions.containsKey(deviceId))
            "Update Phone Connect on both devices to share clipboard text."
            else "Connect to the device before sending the clipboard.")
        else return clipboard.send(text)
        return false
    }

    override fun dismissClipboard(id: String) {
        mutableState.update { state ->
            state.copy(clipboardHistory = state.clipboardHistory.filterNot { it.id == id })
        }
    }

    override fun clearClipboardHistory() {
        mutableState.update { it.copy(clipboardHistory = emptyList()) }
    }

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

    private fun attachFiles(socket: SSLSocket, output: DataOutputStream, remote: DeviceIdentity): Files? {
        val save = saveDownload ?: return null
        return Files(
            socket = socket,
            output = output,
            directory = store.directory,
            scope = scope,
            publish = save,
            prompt = { offer, show ->
                mutableState.update { state ->
                    state.copy(incomingFiles = if (show) state.incomingFiles + offer
                        else state.incomingFiles.filterNot { it.id == offer.id })
                }
            },
            report = ::reportError,
            localId = store.id,
            peer = remote,
            onProgress = { progress ->
                mutableState.update { state ->
                    val updated = if (state.transfers.any { it.request.id == progress.request.id }) {
                        state.transfers.map { if (it.request.id == progress.request.id) progress else it }
                    } else state.transfers + progress
                    val (active, finished) = updated.partition { it.isActive }
                    state.copy(transfers = finished.takeLast(10) + active)
                }
            },
        ).also { fileSessions[socket] = it }
    }

    fun sendFile(deviceId: String, name: String, size: Long, open: () -> InputStream) {
        val files = sessions[deviceId]?.let(fileSessions::get)
        if (files == null) reportError(if (sessions.containsKey(deviceId))
            "Update Phone Connect on both devices to send files."
            else "Connect to the device before sending a file.")
        else files.send(name, size, open)
    }

    override fun approveIncomingFile(id: String, approve: Boolean) {
        scope.launch { fileSessions.values.forEach { it.decide(id, approve) } }
    }

    override fun cancelTransfer(id: String) {
        scope.launch { fileSessions.values.forEach { it.cancel(id) } }
    }

    private fun trustsPhone(deviceId: String, encodedKey: String): Boolean =
        store.trustedDevices().any { it.identity.id == deviceId && it.publicKey == encodedKey }

    private fun validateInvitation(token: String) {
        val offer = invitation?.payload ?: error("Create a new pairing code")
        offer.validateTime(now())
        require(MessageDigest.isEqual(offer.token.toByteArray(), token.toByteArray())) { "Invalid pairing token" }
    }

    private fun updateRemoteName(id: String, name: String) {
        if (state.value.trustedDevices.find { it.identity.id == id }?.identity?.name == name) return
        synchronized(store) {
            val trusted = store.trustedDevices().find { it.identity.id == id } ?: return
            if (trusted.identity.name != name) {
                store.saveTrust(trusted.copy(identity = trusted.identity.copy(name = name)))
                refreshTrust()
            }
        }
    }

    private fun refreshTrust() { mutableState.update { it.copy(trustedDevices = store.trustedDevices()) } }

    private fun connection(id: String, status: ConnectionStatus, detail: String) {
        mutableState.update { state -> state.copy(connections = state.connections.filterNot { it.deviceId == id } +
            ConnectionState(id, status, detail = detail)) }
    }

    override fun disconnect(deviceId: String) {
        val socket = sessions.remove(deviceId)
        socket?.let { remoteSessions.remove(it)?.close() }
        refreshRemotePeers()
        connection(deviceId, ConnectionStatus.Disconnected, "Disconnected")
        mutableState.update { it.copy(message = "Disconnected") }
        // Conscrypt sends TLS close_notify during close(), so teardown is network I/O too.
        if (socket != null) scope.launch { runCatching { socket.close() } }
    }

    override fun revoke(deviceId: String) {
        scope.launch {
            runCatching {
                store.removeTrust(deviceId)
                refreshTrust()
                sessions[deviceId]?.let { socket ->
                    remoteSessions.remove(socket)?.close()
                    refreshRemotePeers()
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
            store.rename(name.trim())
            synchronized(invitationLock) {
                invitation = null
                mutableState.update {
                    it.copy(device = store.identity(), offer = null, manualCode = null, message = "Device name saved")
                }
            }
        }
    }

    override fun setTheme(theme: ThemePreference) {
        saveSetting("Cannot save appearance") {
            store.setTheme(theme)
            mutableState.update { it.copy(theme = theme) }
        }
    }

    private fun saveSetting(failure: String, save: () -> Unit) {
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

    override fun reportError(message: String) { mutableState.update { it.copy(message = message) } }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        settings.close()
        synchronized(invitationLock) {
            approval?.complete(false)
            invitation = null
        }
        remoteSessions.values.forEach { it.close() }
        scope.launch {
            runCatching { listener?.close() }
            discoverySocket?.close()
            sockets.forEach { runCatching { it.close() } }
            settingsWriter.join()
            scope.cancel()
        }
    }

    companion object { const val DEFAULT_PORT = 47589 }
}
