package application.phoneconnect.connection.transport

import application.phoneconnect.connection.pairing.LegacyProtocolRequired
import application.phoneconnect.connection.pairing.Pairing
import application.phoneconnect.connection.pairing.PairingNoLongerTrusted
import application.phoneconnect.connection.peers.PeerSessions
import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger
import javax.net.ssl.SSLSocket
import kotlin.io.encoding.Base64

internal class ClientConnection(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<AppState>,
    private val scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val sessions: ConcurrentHashMap<String, SSLSocket>,
    private val sockets: MutableSet<SSLSocket>,
    private val pairing: Pairing,
    private val features: PeerSessions,
) {
    val connecting = AtomicBoolean(false)
    private val attempts = mutableMapOf<String, Any>()
    private var pendingAttempt: Any? = null

    fun open(
        expected: DeviceIdentity,
        endpoint: Endpoint,
        pin: String,
        token: String,
        protocols: List<String>,
        now: () -> Long,
        protocol: String = protocols.last(),
    ) {
        val attempt = Any()
        synchronized(sessions) {
            if (closed.get() || connecting.get() || sessions.containsKey(expected.id)) return
            connecting.set(true)
            pendingAttempt = attempt
            attempts[expected.id] = attempt
            mutableState.update {
                it
                    .withConnection(expected.id, ConnectionStatus.Connecting, "Connecting over the local network…")
                    .copy(busy = true)
                    .withMessage(null)
            }
        }
        scope.launch { connect(expected, endpoint, pin, token, protocols, now, protocol, attempt) }
    }

    private suspend fun connect(
        expected: DeviceIdentity,
        endpoint: Endpoint,
        pin: String,
        token: String,
        protocols: List<String>,
        now: () -> Long,
        protocol: String,
        attempt: Any,
    ) {
        var socket: SSLSocket? = null
        var retryLegacy = false
        try {
            socket =
                withContext(Dispatchers.IO) {
                    pinnedContext(pin).socketFactory.createSocket()
                } as SSLSocket
            sockets.add(socket)
            socket.configure()
            withContext(Dispatchers.IO) {
                socket.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MILLIS)
            }
            withContext(Dispatchers.IO) {
                socket.startHandshake()
            }
            authenticate(socket, expected, endpoint, pin, token, protocol, now, attempt)
        } catch (_: LegacyProtocolRequired) {
            retryLegacy = true
        } catch (_: PairingNoLongerTrusted) {
            if (ownsAttempt(expected.id, attempt)) pairing.trusted.forgetPc(expected.id, pin)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            connectionFailed(expected, token, error, attempt)
        } catch (error: GeneralSecurityException) {
            connectionFailed(expected, token, error, attempt)
        } catch (error: IllegalArgumentException) {
            connectionFailed(expected, token, error, attempt)
        } catch (error: IllegalStateException) {
            connectionFailed(expected, token, error, attempt)
        } catch (error: SecurityException) {
            connectionFailed(expected, token, error, attempt)
        } finally {
            socket?.let {
                sockets.remove(it)
                runCatching { it.close() }
                features.close(it)
            }
            if (finishAttempt(expected.id, socket, attempt, retryLegacy)) {
                open(expected, endpoint, pin, token, protocols, now, protocols[protocols.indexOf(protocol) - 1])
            }
        }
    }

    private fun ownsAttempt(
        deviceId: String,
        attempt: Any,
    ): Boolean = synchronized(sessions) { !closed.get() && attempts[deviceId] === attempt }

    internal fun finishAttempt(
        deviceId: String,
        socket: SSLSocket?,
        attempt: Any,
        retryLegacy: Boolean,
    ): Boolean =
        synchronized(sessions) {
            if (socket != null) sessions.remove(deviceId, socket)
            if (pendingAttempt === attempt) {
                pendingAttempt = null
                connecting.set(false)
            }
            val owned = attempts.remove(deviceId, attempt)
            if (owned && !retryLegacy) {
                mutableState.update {
                    it
                        .withConnection(deviceId, ConnectionStatus.Disconnected, "Disconnected")
                        .copy(busy = connecting.get())
                }
            }
            owned && retryLegacy && !closed.get()
        }

    private suspend fun authenticate(
        socket: SSLSocket,
        expected: DeviceIdentity,
        endpoint: Endpoint,
        pin: String,
        token: String,
        protocol: String,
        now: () -> Long,
        attempt: Any,
    ) {
        socket.withDataStreams { input, output ->
            val remote = pairing.handshake.authenticatePc(socket, input, output, expected, token, protocol)
            if (registerPc(socket, remote, endpoint, pin, token, now())) {
                features.attach(socket, output, remote, protocol)
                mutableState.update {
                    it
                        .withConnection(
                            remote.id,
                            ConnectionStatus.Connected,
                            "Authenticated · Local network · TLS 1.2",
                        ).copy(busy = false)
                        .withMessage("Connected to ${remote.name}")
                }
                synchronized(sessions) {
                    if (pendingAttempt === attempt) {
                        pendingAttempt = null
                        connecting.set(false)
                    }
                }
                receive(socket, input, output, remote)
            }
        }
    }

    private fun registerPc(
        socket: SSLSocket,
        remote: DeviceIdentity,
        endpoint: Endpoint,
        pin: String,
        token: String,
        pairedAt: Long,
    ): Boolean {
        val certificate = socket.session.peerCertificates.first() as X509Certificate
        val registered =
            synchronized(store) {
                val previous = store.trustedDevices().find { it.identity.id == remote.id }
                // A local revoke during a reconnect must never restore trust.
                if (token.isEmpty() && previous?.certificateFingerprint != pin) {
                    false
                } else {
                    store.saveTrust(
                        TrustedDevice(
                            remote,
                            Base64.Default.encode(certificate.publicKey.encoded),
                            pin,
                            endpoint,
                            previous?.pairedAtEpochMillis ?: pairedAt,
                        ),
                    )
                    synchronized(sessions) { sessions[remote.id] = socket }
                    true
                }
            }
        if (registered) pairing.trusted.refreshTrust()
        return registered
    }

    private suspend fun receive(
        socket: SSLSocket,
        input: DataInputStream,
        output: DataOutputStream,
        remote: DeviceIdentity,
    ) = coroutineScope {
        val heartbeat =
            launch {
                try {
                    delay(HEARTBEAT_INTERVAL_MILLIS)
                    while (!closed.get() && !socket.isClosed) {
                        synchronized(socket) {
                            output.writeUTF("PING")
                            output.writeUTF(store.identity().name)
                            output.flush()
                        }
                        delay(HEARTBEAT_INTERVAL_MILLIS)
                    }
                } finally {
                    runCatching { socket.close() }
                }
            }
        try {
            while (!closed.get() && !socket.isClosed) {
                val reply = input.readUTF()
                if (reply == PAIRING_REVOKED) throw PairingNoLongerTrusted()
                if (!features.handle(socket, reply, input, remote)) {
                    check(reply == "PONG") { "Invalid connection response" }
                    pairing.trusted.updateRemoteName(remote.id, input.readUTF())
                }
            }
        } finally {
            heartbeat.cancel()
        }
    }

    private fun connectionFailed(
        expected: DeviceIdentity,
        token: String,
        error: Exception,
        attempt: Any,
    ) {
        if (!ownsAttempt(expected.id, attempt) ||
            mutableState.value.connections
                .find { it.deviceId == expected.id }
                ?.status == ConnectionStatus.Disconnected
        ) {
            return
        }
        Logger.getLogger("PhoneConnect").log(Level.WARNING, "Client connection ended", error)
        val message =
            when (error) {
                is ConnectException, is SocketTimeoutException -> {
                    "Couldn't reach ${expected.name}. " +
                        "Open Phone Connect on the PC and check the local network connection."
                }

                else -> {
                    if (token.isNotEmpty()) {
                        "Pairing failed: ${error.message ?: "PC unavailable"}. " +
                            "Check the local network and try a new code."
                    } else {
                        "Couldn't connect to ${expected.name}. " +
                            "If the pairing was revoked, create a new pairing code on Windows."
                    }
                }
            }
        mutableState.update { it.withMessage(message) }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MILLIS = 8000
    }
}
