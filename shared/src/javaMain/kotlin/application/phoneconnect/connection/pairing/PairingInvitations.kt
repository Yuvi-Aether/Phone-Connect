package application.phoneconnect.connection.pairing

import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.security.InstallationStore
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
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

internal class PairingInvitations(
    private val store: InstallationStore,
    private val mutableState: MutableStateFlow<AppState>,
    private val scope: CoroutineScope,
    private val closed: AtomicBoolean,
    private val serverFingerprint: String?,
    private val now: () -> Long,
) {
    private val creatingInvitation = AtomicBoolean(false)
    private val invitationLock = Any()
    private var invitation: ManualInvitation? = null
    private var approval: CompletableDeferred<Boolean>? = null
    val active: Boolean get() =
        synchronized(invitationLock) {
            invitation?.payload?.expiresAtEpochMillis?.let { it > now() } == true
        }

    fun expireInvitation() {
        synchronized(invitationLock) {
            if (invitation?.let { it.payload.expiresAtEpochMillis <= now() } == true) {
                invitation = null
                mutableState.update {
                    it
                        .copy(
                            offer = null,
                            manualCode = null,
                        ).withMessage("Pairing code expired. Create a new code.")
                }
            }
        }
    }

    fun renameDevice(name: String) {
        store.rename(name.trim())
        synchronized(invitationLock) {
            invitation = null
            mutableState.update {
                it
                    .copy(
                        device = store.identity(),
                        offer = null,
                        manualCode = null,
                    ).withMessage("Device name saved")
            }
        }
    }

    fun cancelInvitation() {
        synchronized(invitationLock) {
            approval?.complete(false)
            invitation = null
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
            scope.launch { publishInvitation(offer) }
        }.onFailure { reportError(it.message ?: "Cannot create pairing code") }
    }

    private fun publishInvitation(offer: PairingPayload) {
        try {
            val manual = ManualInvitation(offer)
            synchronized(invitationLock) {
                if (closed.get() || store.identity() != offer.device) return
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
        } catch (error: java.security.GeneralSecurityException) {
            reportError(error.message ?: "Cannot create pairing code")
        } catch (error: IllegalStateException) {
            reportError(error.message ?: "Cannot create pairing code")
        } finally {
            creatingInvitation.set(false)
        }
    }

    fun approveIncomingDevice(approve: Boolean) {
        synchronized(invitationLock) { approval?.complete(approve) }
    }

    fun validateInvitation(token: String) =
        synchronized(invitationLock) {
            val offer = invitation?.payload ?: error("Create a new pairing code")
            offer.validateTime(now())
            require(
                MessageDigest.isEqual(
                    offer.token.toByteArray(),
                    token.toByteArray(),
                ),
            ) { "Invalid pairing token" }
        }

    fun sendPairingOffer(
        input: DataInputStream,
        output: DataOutputStream,
    ) {
        val manual =
            synchronized(invitationLock) {
                invitation?.takeIf { it.payload.expiresAtEpochMillis > now() }
            } ?: return
        if (manual.proveToPhone(input, output)) {
            synchronized(invitationLock) {
                if (invitation === manual && manual.payload.expiresAtEpochMillis > now()) {
                    output.writeUTF(manual.payload.encode())
                    output.flush()
                }
            }
        }
    }

    suspend fun confirmPhone(
        remote: DeviceIdentity,
        token: String,
    ): Boolean {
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
        return try {
            withTimeout(PAIRING_CONSENT_MILLIS.milliseconds) { decision.await() }
        } finally {
            synchronized(invitationLock) {
                approval = null
                mutableState.update { it.copy(incomingDevice = null) }
            }
        }
    }

    private fun reportError(message: String) {
        mutableState.update { it.withMessage(message) }
    }

    private companion object {
        const val PAIRING_CONSENT_MILLIS = 60_000L
    }
}
