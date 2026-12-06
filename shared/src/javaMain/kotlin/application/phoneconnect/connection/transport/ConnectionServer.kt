package application.phoneconnect.connection.transport

import application.phoneconnect.connection.ConnectionRuntime
import application.phoneconnect.connection.pairing.PhoneHandshake
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.Endpoint
import application.phoneconnect.model.TrustedDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.util.concurrent.Semaphore
import java.util.logging.Level
import java.util.logging.Logger
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

internal class ConnectionServer(
    private val connection: ConnectionRuntime,
) {
    private val workers = Semaphore(8)

    @Volatile var listener: SSLServerSocket? = null

    fun startServer() {
        try {
            val context = connection.serverContext ?: return
            val server = context.serverSocketFactory.createServerSocket() as SSLServerSocket
            listener = server
            server.reuseAddress = true
            server.receiveBufferSize = NETWORK_BUFFER_SIZE
            server.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), connection.listenPort))
            connection.scope.launch { connection.pairing.search.startDiscovery(server.localPort) }
            if (connection.closed.get()) {
                server.close()
                return
            }
            refreshAddresses(server.localPort)
            while (!connection.closed.get()) {
                val socket = server.accept() as SSLSocket
                if (!workers.tryAcquire()) {
                    socket.close()
                    continue
                }
                connection.sockets.add(socket)
                connection.scope.launch {
                    try {
                        serve(socket)
                    } finally {
                        connection.sockets.remove(socket)
                        runCatching { socket.close() }
                        workers.release()
                    }
                }
            }
        } catch (error: java.io.IOException) {
            listenerFailed(error)
        } catch (error: SecurityException) {
            listenerFailed(error)
        } catch (error: IllegalArgumentException) {
            listenerFailed(error)
        } catch (error: IllegalStateException) {
            listenerFailed(error)
        }
    }

    private fun listenerFailed(error: Exception) {
        if (!connection.closed.get()) {
            connection.reportError(
                "LAN listener unavailable: ${error.message}. Check port ${connection.listenPort} and restart.",
            )
        }
    }

    fun refreshAddresses(port: Int) {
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
        connection.mutableState.update { it.copy(localAddresses = addresses) }
    }

    suspend fun serve(socket: SSLSocket) {
        var remoteId: String? = null
        try {
            socket.configure()
            socket.startHandshake()
            socket.withDataStreams { input, output ->
                val protocol = input.readUTF()
                require(protocol in connection.protocols) { "Unsupported connection protocol" }
                val authenticated =
                    connection.pairing.handshake.authenticatePhone(
                        input,
                        output,
                        protocol,
                        connection.sessions::containsKey,
                    )
                        ?: return@withDataStreams
                if (registerPhone(socket, output, authenticated) { remoteId = authenticated.device.id }) {
                    val remote = authenticated.device
                    connection.pairing.trusted.refreshTrust()
                    connection.features.attach(socket, output, remote, protocol, authenticated.publicKey)
                    connection.mutableState.update {
                        it
                            .withConnection(
                                remote.id,
                                ConnectionStatus.Connected,
                                "Authenticated · Local network · TLS 1.2",
                            ).withMessage("Connected to ${remote.name}")
                    }
                    receivePhone(socket, input, output, remote)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: java.io.IOException) {
            phoneDisconnected(remoteId, socket, error)
        } catch (error: java.security.GeneralSecurityException) {
            phoneDisconnected(remoteId, socket, error)
        } catch (error: IllegalArgumentException) {
            phoneDisconnected(remoteId, socket, error)
        } catch (error: IllegalStateException) {
            phoneDisconnected(remoteId, socket, error)
        } finally {
            runCatching { socket.close() }
            connection.features.close(socket)
            remoteId?.let { removePhone(it, socket) }
        }
    }

    internal fun removePhone(
        deviceId: String,
        socket: SSLSocket,
    ) {
        synchronized(connection.sessions) {
            if (connection.sessions.remove(deviceId, socket)) {
                connection.mutableState.update {
                    it.withConnection(deviceId, ConnectionStatus.Disconnected, "Disconnected")
                }
            }
        }
    }

    fun registerPhone(
        socket: SSLSocket,
        output: DataOutputStream,
        authenticated: PhoneHandshake,
        onRegistered: () -> Unit,
    ): Boolean {
        val remote = authenticated.device
        val encodedKey = authenticated.publicKey
        // A revocation made during a reconnect handshake must not recreate trust.
        return synchronized(connection.store) {
            if (!authenticated.pairing && !connection.pairing.trusted.trustsPhone(remote.id, encodedKey)) {
                output.writeRevoked()
                return@synchronized false
            }
            synchronized(connection.sessions) {
                check(connection.sessions.putIfAbsent(remote.id, socket) == null) { "Device already connected" }
            }
            onRegistered()
            val previous = connection.store.trustedDevices().find { it.identity.id == remote.id }
            connection.store.saveTrust(
                TrustedDevice(
                    remote,
                    encodedKey,
                    null,
                    null,
                    previous?.pairedAtEpochMillis ?: connection.now(),
                    previous?.alwaysAllowControl == true && previous.publicKey == encodedKey,
                    previous?.alwaysAllowGamepad == true && previous.publicKey == encodedKey,
                ),
            )
            synchronized(socket) {
                output.writeUTF("READY")
                output.flush()
            }
            true
        }
    }

    fun receivePhone(
        socket: SSLSocket,
        input: DataInputStream,
        output: DataOutputStream,
        remote: DeviceIdentity,
    ) {
        while (!connection.closed.get() && !socket.isClosed) {
            val command = input.readUTF()
            if (command == "REVOKE") {
                connection.store.removeTrust(remote.id)
                connection.pairing.trusted.refreshTrust()
                return
            }
            if (connection.state.value.trustedDevices
                    .none { it.identity.id == remote.id }
            ) {
                synchronized(socket) { output.writeRevoked() }
                return
            }
            if (connection.features.handle(socket, command, input, remote)) continue
            require(command == "PING")
            val name = input.readUTF()
            connection.pairing.trusted.updateRemoteName(remote.id, name)
            synchronized(socket) {
                output.writeUTF("PONG")
                output.writeUTF(connection.store.identity().name)
                output.flush()
            }
        }
    }

    fun phoneDisconnected(
        id: String?,
        socket: SSLSocket,
        error: Exception,
    ) {
        if (id != null && !connection.closed.get() && connection.sessions[id] === socket) {
            Logger.getLogger("PhoneConnect").log(Level.WARNING, "Server connection ended", error)
            connection.reportError("Phone disconnected. Reconnect from the phone.")
        }
    }
}
