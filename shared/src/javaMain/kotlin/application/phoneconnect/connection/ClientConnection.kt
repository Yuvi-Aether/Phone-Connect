package application.phoneconnect.connection

import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.logging.Logger
import javax.net.ssl.SSLSocket
import kotlin.io.encoding.Base64

internal class ClientConnection(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<PairingState>,
    private val scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val sessions: ConcurrentHashMap<String, SSLSocket>,
    private val sockets: MutableSet<SSLSocket>,
    private val pairing: Pairing,
    private val features: PeerSessions,
) {
    val connecting = AtomicBoolean(false)

    fun open(
        expected: DeviceIdentity,
        endpoint: Endpoint,
        pin: String,
        token: String,
        protocols: List<String>,
        now: () -> Long,
        protocol: String = protocols.last(),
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
                val remote = pairing.authenticatePc(socket, input, output, expected, token, protocol)
                val certificate =
                    socket.session.peerCertificates.first() as java.security.cert.X509Certificate
                synchronized(store) {
                    val previous = store.trustedDevices().find { it.identity.id == remote.id }
                    // A local revoke during a reconnect must never restore trust.
                    if (token.isEmpty() && previous?.certificateFingerprint != pin) return@launch
                    store.saveTrust(
                        TrustedDevice(
                            remote,
                            Base64.Default.encode(certificate.publicKey.encoded),
                            pin,
                            endpoint,
                            previous?.pairedAtEpochMillis ?: now(),
                        ),
                    )
                    sessions[remote.id] = socket
                }
                pairing.refreshTrust()
                features.attach(socket, output, remote, protocol)
                connection(
                    remote.id,
                    ConnectionStatus.Connected,
                    "Authenticated · Local network · TLS 1.2",
                )
                mutableState.update {
                    it.copy(
                        busy = false,
                        message = "Connected to ${remote.name}",
                    )
                }
                connecting.set(false)
                coroutineScope {
                    // Read continuously so a PC revocation is processed even between heartbeats.
                    val heartbeat =
                        launch {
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
                            if (features.handle(socket, reply, input, remote)) continue
                            check(reply == "PONG") { "Invalid connection response" }
                            pairing.updateRemoteName(remote.id, input.readUTF())
                        }
                    } finally {
                        heartbeat.cancel()
                    }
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
                                it.copy(
                                    trustedDevices = store.trustedDevices(),
                                    pairAgainDevice = saved.identity,
                                )
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!closed.get() && socket?.isClosed != true) {
                    Logger
                        .getLogger("PhoneConnect")
                        .log(Level.WARNING, "Client connection ended", error)
                    val message =
                        when {
                            error is ConnectException || error is SocketTimeoutException -> {
                                "Couldn't reach ${expected.name}. " +
                                    "Open Phone Connect on the PC and check the local network connection."
                            }

                            token.isNotEmpty() -> {
                                "Pairing failed: ${error.message ?: "PC unavailable"}. " +
                                    "Check the local network and try a new code."
                            }

                            else -> {
                                "Couldn't connect to ${expected.name}. " +
                                    "If the pairing was revoked, create a new pairing code on Windows."
                            }
                        }
                    reportError(message)
                }
            } finally {
                socket?.let {
                    sessions.remove(expected.id, it)
                    sockets.remove(it)
                    runCatching { it.close() }
                    features.close(it)
                }
                connecting.set(false)
                if (retryLegacy && !closed.get()) {
                    val fallback = protocols[protocols.indexOf(protocol) - 1]
                    open(expected, endpoint, pin, token, protocols, now, fallback)
                } else {
                    mutableState.update { it.copy(busy = false) }
                    connection(expected.id, ConnectionStatus.Disconnected, "Disconnected")
                }
            }
        }
    }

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

    private fun reportError(message: String) {
        mutableState.update { it.copy(message = message) }
    }
}
