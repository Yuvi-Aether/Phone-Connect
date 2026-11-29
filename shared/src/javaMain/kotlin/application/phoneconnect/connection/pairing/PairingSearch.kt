package application.phoneconnect.connection.pairing

import application.phoneconnect.model.AppState
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.isShortPairingCode
import application.phoneconnect.pairing.normalizePairingCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket

internal class PairingSearch(
    private val mutableState: MutableStateFlow<AppState>,
    private val scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val sockets: MutableSet<SSLSocket>,
    private val listenPort: Int,
    private val now: () -> Long,
    private val invitations: PairingInvitations,
) {
    private val findingPc = AtomicBoolean(false)

    @Volatile private var discoverySocket: DatagramSocket? = null

    fun startDiscovery(port: Int) {
        try {
            DatagramSocket(InetSocketAddress("0.0.0.0", port)).use { socket ->
                discoverySocket = socket
                if (closed.get()) return
                servePairingDiscovery(socket) {
                    invitations.active
                }
            }
        } catch (_: java.io.IOException) {
            // QR and direct address entry remain available if discovery is blocked.
        }
    }

    fun closeDiscovery() {
        discoverySocket?.close()
    }

    fun scanPairingCode(raw: String) {
        runCatching { PairingPayload.parse(raw.trim(), now()) }
            .onSuccess { offer ->
                mutableState.update {
                    it.copy(
                        scannedOffer = offer,
                        message = null,
                    )
                }
            }.onFailure { reportError(it.message ?: "Invalid pairing code") }
    }

    fun cancelScannedDevice() {
        mutableState.update { it.copy(scannedOffer = null) }
    }

    private fun reportError(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    fun findPcByCode(
        code: String,
        host: String,
        connecting: AtomicBoolean,
    ) {
        val (normalizedCode, endpoint) =
            runCatching { searchParameters(code, host) }.getOrElse {
                reportError(checkNotNull(it.message))
                return
            }
        if (closed.get() || connecting.get() || !findingPc.compareAndSet(false, true)) return
        mutableState.update { it.copy(findingPc = true, message = null, scannedOffer = null) }
        scope.launch {
            try {
                val candidates = endpoint?.let(::listOf) ?: findPairingEndpoints(listenPort)
                check(candidates.isNotEmpty()) { "No PC found. Check the local network or enter the PC address." }
                val offer = candidates.firstNotNullOfOrNull { lookup(it, normalizedCode) }
                checkNotNull(
                    offer,
                ) { "No PC matched that code. Check the code and PC address, or create a fresh code." }
                mutableState.update { it.copy(scannedOffer = offer) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: java.io.IOException) {
                if (!closed.get()) reportError(error.message ?: "Cannot find the PC.")
            } catch (error: IllegalStateException) {
                if (!closed.get()) reportError(error.message ?: "Cannot find the PC.")
            } finally {
                findingPc.set(false)
                mutableState.update { it.copy(findingPc = false) }
            }
        }
    }

    private fun searchParameters(
        code: String,
        host: String,
    ): Pair<String, Endpoint?> {
        val normalized = normalizePairingCode(code)
        require(isShortPairingCode(normalized)) { "Enter the 12 characters shown on the PC." }
        val endpoint =
            runCatching { host.trim().takeIf { it.isNotEmpty() }?.let { Endpoint(it, listenPort) } }
                .getOrElse { throw IllegalArgumentException("Enter the local IPv4 address shown on the PC.", it) }
        return normalized to endpoint
    }

    private fun lookup(
        endpoint: Endpoint,
        code: String,
    ): PairingPayload? {
        if (closed.get()) throw CancellationException("Pairing search closed")
        return runCatching {
            lookupPairingOffer(endpoint, code, now) { socket, opened ->
                if (opened) {
                    sockets.add(socket)
                    if (closed.get()) socket.close()
                } else {
                    sockets.remove(socket)
                }
            }
        }.getOrNull()
    }
}
