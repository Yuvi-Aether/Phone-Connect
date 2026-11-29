package application.phoneconnect.connection.pairing

import application.phoneconnect.connection.ConnectionRuntime
import application.phoneconnect.connection.Controller
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PairingActions
import kotlinx.coroutines.flow.update

internal class PairingNoLongerTrusted : Exception()

internal class LegacyProtocolRequired : Exception()

internal data class PhoneHandshake(
    val device: DeviceIdentity,
    val publicKey: String,
    val pairing: Boolean,
)

internal class Pairing(
    private val runtime: ConnectionRuntime,
) : PairingActions {
    val invitations =
        PairingInvitations(
            runtime.store,
            runtime.mutableState,
            runtime.scope,
            runtime.closed,
            runtime.serverFingerprint,
            runtime.now,
        )
    val trusted = TrustedPeers(runtime.store, runtime.mutableState)
    val search =
        PairingSearch(
            runtime.mutableState,
            runtime.scope,
            runtime.closed,
            runtime.sockets,
            runtime.listenPort,
            runtime.now,
            invitations,
        )
    val handshake = PairingHandshake(runtime.store, invitations, trusted)

    override fun createPairingCode(host: String) =
        invitations.createPairingCode(
            host,
            runtime.server.listener
                ?.takeIf { it.isBound && !it.isClosed }
                ?.localPort,
        )

    override fun scanPairingCode(raw: String) = search.scanPairingCode(raw)

    override fun findPcByCode(
        code: String,
        host: String,
    ) = search.findPcByCode(code, host, runtime.client.connecting)

    override fun cancelScannedDevice() = search.cancelScannedDevice()

    override fun approveIncomingDevice(approve: Boolean) = invitations.approveIncomingDevice(approve)

    override fun dismissPairAgain() = trusted.dismissPairAgain()

    override fun confirmScannedDevice() {
        val offer = runtime.state.value.scannedOffer ?: return
        runCatching { offer.validateTime(runtime.now()) }
            .onSuccess {
                if (!runtime.client.connecting.get()) {
                    runtime.mutableState.update { it.copy(scannedOffer = null) }
                    runtime.client.open(
                        offer.device,
                        offer.endpoint,
                        offer.certificateFingerprint,
                        offer.token,
                        runtime.protocols,
                        runtime.now,
                    )
                }
            }.onFailure { runtime.reportError(it.message ?: "Code expired") }
    }

    override fun connect(deviceId: String) {
        val device = runtime.store.trustedDevices().find { it.identity.id == deviceId }
        when {
            device == null -> {
                runtime.reportError("This pairing is gone. Create a new pairing code on Windows.")
            }

            device.endpoint == null -> {
                runtime.reportError("Reconnect from the phone.")
            }

            device.certificateFingerprint == null -> {
                runtime.reportError("Pair this device again.")
            }

            else -> {
                runtime.client.open(
                    device.identity,
                    device.endpoint,
                    device.certificateFingerprint,
                    "",
                    runtime.protocols,
                    runtime.now,
                )
            }
        }
    }

    override fun connectToAddress(
        deviceId: String,
        host: String,
    ) {
        if (runtime.sessions.containsKey(deviceId)) {
            runtime.reportError("Disconnect this PC before changing its network address.")
            return
        }
        runCatching {
            val device =
                checkNotNull(runtime.store.trustedDevices().find { it.identity.id == deviceId }) {
                    "Pair this PC first from Devices."
                }
            val pin = checkNotNull(device.certificateFingerprint) { "Pair this PC again." }
            val endpoint =
                runCatching { Endpoint(host.trim(), device.endpoint?.port ?: Controller.DEFAULT_PORT) }
                    .getOrElse {
                        throw IllegalArgumentException(
                            "Enter the local IPv4 address shown by the Windows app.",
                            it,
                        )
                    }
            runtime.client.open(device.identity, endpoint, pin, "", runtime.protocols, runtime.now)
        }.onFailure { runtime.reportError(checkNotNull(it.message)) }
    }
}
