package application.phoneconnect.connection

import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.PairingState
import application.phoneconnect.pairing.isShortPairingCode
import application.phoneconnect.pairing.normalizePairingCode
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.publicKey
import application.phoneconnect.security.randomToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import kotlin.io.encoding.Base64

internal class PairingNoLongerTrusted : Exception()

internal class LegacyProtocolRequired : Exception()

internal data class PhoneHandshake(
    val device: DeviceIdentity,
    val publicKey: String,
    val pairing: Boolean,
)

internal class Pairing(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<PairingState>,
    private val scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val sockets: MutableSet<SSLSocket>,
    private val serverFingerprint: String?,
    private val listenPort: Int,
    private val now: () -> Long,
) {
    private val findingPc = AtomicBoolean(false)
    private val creatingInvitation = AtomicBoolean(false)
    private val invitationLock = Any()
    private var invitation: ManualInvitation? = null
    private var approval: CompletableDeferred<Boolean>? = null

    @Volatile
    private var discoverySocket: DatagramSocket? = null

    fun expireInvitation() {
        synchronized(invitationLock) {
            if (invitation?.let { it.payload.expiresAtEpochMillis <= now() } == true) {
                invitation = null
                mutableState.update {
                    it.copy(
                        offer = null,
                        manualCode = null,
                        message = "Pairing code expired. Create a new code.",
                    )
                }
            }
        }
    }

    fun authenticatePc(
        socket: SSLSocket,
        input: DataInputStream,
        output: DataOutputStream,
        expected: DeviceIdentity,
        token: String,
        protocol: String,
    ): DeviceIdentity {
        val local = store.identity()
        val mode = if (token.isEmpty()) "CONNECT" else "PAIR"
        output.writeUTF(protocol)
        output.writeUTF(mode)
        output.writeDevice(local)
        output.writeUTF(Base64.Default.encode(store.keys.public.encoded))
        output.writeUTF(token)
        output.flush()
        val greeting =
            try {
                input.readUTF()
            } catch (error: EOFException) {
                if (protocol != PROTOCOL) throw LegacyProtocolRequired()
                throw error
            }
        check(greeting == "CHALLENGE") { "PC refused this connection. Pair again." }
        val challenge = input.readBlock(32)
        output.writeBlock(
            sign(
                store.keys,
                proofData(mode, local, token, challenge, protocol),
            ),
        )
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
        return remote
    }

    suspend fun authenticatePhone(
        input: DataInputStream,
        output: DataOutputStream,
        protocol: String,
        isConnected: (String) -> Boolean,
    ): PhoneHandshake? {
        val mode = input.readUTF()
        if (mode == LOOKUP_PAIRING_CODE) {
            val manual =
                synchronized(invitationLock) {
                    invitation?.takeIf { it.payload.expiresAtEpochMillis > now() }
                } ?: return null
            if (!manual.proveToPhone(input, output)) return null
            synchronized(invitationLock) {
                if (invitation !== manual || manual.payload.expiresAtEpochMillis <= now()) return null
                output.writeUTF(manual.payload.encode())
                output.flush()
            }
            return null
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
        if (mode == "CONNECT") {
            require(token.isEmpty())
        } else {
            synchronized(invitationLock) { validateInvitation(token) }
        }
        val challenge = ByteArray(32).also(SecureRandom()::nextBytes)
        output.writeUTF("CHALLENGE")
        output.writeBlock(challenge)
        output.flush()
        val proof = input.readBlock(512)
        check(
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(proofData(mode, remote, token, challenge, protocol))
                verify(proof)
            },
        ) { "Device authentication failed" }
        if (mode == "CONNECT" && !trustsPhone(remote.id, encodedKey)) {
            output.writeRevoked()
            return null
        }
        if (mode == "PAIR") {
            val decision =
                synchronized(invitationLock) {
                    validateInvitation(token)
                    check(approval == null) { "Another pairing request is pending" }
                    invitation = null // Consume once, before waiting for consent.
                    CompletableDeferred<Boolean>().also {
                        approval = it
                        mutableState.update { state ->
                            state.copy(
                                offer = null,
                                manualCode = null,
                                incomingDevice = remote,
                            )
                        }
                    }
                }
            val accepted =
                try {
                    withTimeout(60_000) { decision.await() }
                } finally {
                    synchronized(invitationLock) {
                        approval = null
                        mutableState.update { it.copy(incomingDevice = null) }
                    }
                }
            if (!accepted) {
                output.writeUTF("REJECT")
                output.flush()
                return null
            }
        }
        check(!isConnected(remote.id)) { "Device already connected" }
        output.writeUTF("ACCEPT")
        output.writeDevice(store.identity())
        output.flush()
        check(input.readUTF() == "ACK")
        return PhoneHandshake(remote, encodedKey, mode == "PAIR")
    }

    fun renameDevice(name: String) {
        store.rename(name.trim())
        synchronized(invitationLock) {
            invitation = null
            mutableState.update {
                it.copy(
                    device = store.identity(),
                    offer = null,
                    manualCode = null,
                    message = "Device name saved",
                )
            }
        }
    }

    fun cancelInvitation() {
        synchronized(invitationLock) {
            approval?.complete(false)
            invitation = null
        }
    }

    fun closeDiscovery() {
        discoverySocket?.close()
    }

    fun startDiscovery(port: Int) {
        try {
            DatagramSocket(InetSocketAddress("0.0.0.0", port)).use { socket ->
                discoverySocket = socket
                if (closed.get()) return
                servePairingDiscovery(socket) {
                    synchronized(
                        invitationLock,
                    ) { invitation?.payload?.expiresAtEpochMillis?.let { it > now() } == true }
                }
            }
        } catch (_: java.io.IOException) {
            // QR and direct address entry remain available if discovery is blocked.
        }
    }

    fun createPairingCode(
        host: String,
        port: Int?,
    ) {
        runCatching {
            checkNotNull(port) { "LAN listener is not ready" }
            val offer =
                PairingPayload(
                    mutableState.value.device,
                    Endpoint(host, port),
                    requireNotNull(serverFingerprint),
                    randomToken(),
                    now() + PairingPayload.MAX_LIFETIME_MILLIS,
                )
            if (!creatingInvitation.compareAndSet(false, true)) return
            // Build the code key off the UI thread, then publish the QR and code together.
            scope.launch {
                try {
                    val manual = ManualInvitation(offer)
                    synchronized(invitationLock) {
                        if (closed.get() || store.identity() != offer.device) return@launch
                        check(approval == null) { "Approve or reject the pending request first" }
                        invitation = manual
                        mutableState.update {
                            it.copy(
                                offer = offer,
                                manualCode = manual.code,
                                message = null,
                            )
                        }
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

    fun findPcByCode(
        code: String,
        host: String,
        connecting: AtomicBoolean,
    ) {
        val normalizedCode = normalizePairingCode(code)
        if (!isShortPairingCode(normalizedCode)) return reportError("Enter the 12 characters shown on the PC.")
        val address = host.trim()
        val endpoint =
            if (address.isEmpty()) {
                null
            } else {
                runCatching {
                    Endpoint(
                        address,
                        listenPort,
                    )
                }.getOrElse { return reportError("Enter the local IPv4 address shown on the PC.") }
            }
        if (closed.get() || connecting.get() || !findingPc.compareAndSet(false, true)) return
        mutableState.update { it.copy(findingPc = true, message = null, scannedOffer = null) }
        scope.launch {
            try {
                val candidates = endpoint?.let(::listOf) ?: findPairingEndpoints(listenPort)
                check(candidates.isNotEmpty()) { "No PC found. Check the local network or enter the PC address." }
                val offer =
                    candidates.firstNotNullOfOrNull { candidate ->
                        if (closed.get()) return@launch
                        runCatching {
                            lookupPairingOffer(candidate, normalizedCode, now) { socket, opened ->
                                if (opened) {
                                    sockets.add(socket)
                                    if (closed.get()) socket.close()
                                } else {
                                    sockets.remove(socket)
                                }
                            }
                        }.getOrNull()
                    }
                checkNotNull(
                    offer,
                ) { "No PC matched that code. Check the code and PC address, or create a fresh code." }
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

    fun cancelScannedDevice() {
        mutableState.update { it.copy(scannedOffer = null) }
    }

    fun approveIncomingDevice(approve: Boolean) {
        synchronized(invitationLock) { approval?.complete(approve) }
    }

    fun dismissPairAgain() {
        mutableState.update { it.copy(pairAgainDevice = null) }
    }

    fun trustsPhone(
        deviceId: String,
        encodedKey: String,
    ): Boolean = store.trustedDevices().any { it.identity.id == deviceId && it.publicKey == encodedKey }

    private fun validateInvitation(token: String) {
        val offer = invitation?.payload ?: error("Create a new pairing code")
        offer.validateTime(now())
        require(
            MessageDigest.isEqual(
                offer.token.toByteArray(),
                token.toByteArray(),
            ),
        ) { "Invalid pairing token" }
    }

    private fun reportError(message: String) {
        mutableState.update { it.copy(message = message) }
    }

    fun updateRemoteName(
        id: String,
        name: String,
    ) {
        if (mutableState.value.trustedDevices
                .find { it.identity.id == id }
                ?.identity
                ?.name == name
        ) {
            return
        }
        synchronized(store) {
            val trusted = store.trustedDevices().find { it.identity.id == id } ?: return
            if (trusted.identity.name != name) {
                store.saveTrust(trusted.copy(identity = trusted.identity.copy(name = name)))
                refreshTrust()
            }
        }
    }

    fun refreshTrust() {
        mutableState.update { it.copy(trustedDevices = store.trustedDevices()) }
    }
}
