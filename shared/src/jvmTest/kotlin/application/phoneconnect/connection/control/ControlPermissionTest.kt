package application.phoneconnect.connection.control

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.awaitNoRemoteSessions
import application.phoneconnect.connection.awaitRemotePhase
import application.phoneconnect.connection.isConnected
import application.phoneconnect.control.InputKind
import application.phoneconnect.control.PcInput
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlPermissionTest {
    @Test
    fun automaticControlPermissionBelongsToTheAuthenticatedKey() {
        ConnectionFixture(
            pcInput =
                object : PcInput {
                    override fun apply(input: RemoteInput) = Unit

                    override fun release() = Unit
                },
        ).use { devices ->
            devices.pair()
            val paired = devices.pcStore.trustedDevices().single()
            devices.pcStore.saveTrust(
                paired.copy(
                    publicKey =
                        kotlin.io.encoding.Base64.Default
                            .encode(devices.pcStore.keys.public.encoded),
                    alwaysAllowControl = true,
                ),
            )
            devices.requestConsent(RemoteFeature.Control)
            assertEquals(
                RemotePhase.AwaitingConsent,
                devices.pc.state.value.remoteSessions
                    .single()
                    .phase,
            )
        }
    }

    @Test
    fun allowOnceExpiresAndAlwaysAllowPersistsUntilDisabledOrUnpaired() {
        val events = java.util.concurrent.CopyOnWriteArrayList<RemoteInput>()
        ConnectionFixture(
            pcInput =
                object : PcInput {
                    override fun apply(input: RemoteInput) {
                        events.add(input)
                    }

                    override fun release() = Unit
                },
        ).use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            assertFalse(
                devices.pcStore
                    .trustedDevices()
                    .single()
                    .alwaysAllowControl,
            )
            devices.requestConsent(RemoteFeature.Control)
            devices.approveRemote(RemoteFeature.Control)
            devices.pc.stopRemote(phone, RemoteFeature.Control)
            devices.phone.awaitNoRemoteSessions()
            devices.requestConsent(RemoteFeature.Control)
            devices.pc.approveRemote(phone, RemoteFeature.Control, false)
            devices.phone.awaitNoRemoteSessions()

            verifyAutomaticControl(devices, events)
            verifyReconnectPreservesPermission(devices)
            verifyRevocationClearsPermission(devices)
        }
    }

    private fun verifyAutomaticControl(
        devices: ConnectionFixture,
        events: List<RemoteInput>,
    ) {
        val pc = devices.pcStore.id
        val phone = devices.phoneStore.id
        devices.pc.setAlwaysAllowControl(phone, true)
        awaitCondition {
            devices.pc.state.value.trustedDevices
                .any { it.identity.id == phone && it.alwaysAllowControl == true }
        }
        assertTrue(
            InstallationStore(
                File(devices.directory, "pc"),
                DevicePlatform.Windows,
                "Ignored",
            ).trustedDevices().single().alwaysAllowControl,
        )
        devices.phone.requestRemote(pc, RemoteFeature.Control)
        devices.phone.awaitRemotePhase(RemotePhase.Active)
        devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.DragStart))
        devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.Move, 30, 4))
        devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.DragEnd))
        awaitCondition { events.size == 3 }
        assertEquals(
            listOf(InputKind.DragStart, InputKind.Move, InputKind.DragEnd),
            events.map { it.kind },
        )
    }

    private fun verifyReconnectPreservesPermission(devices: ConnectionFixture) {
        val pc = devices.pcStore.id
        devices.phone.disconnect(pc)
        awaitCondition { !isConnected(devices.pc) && !isConnected(devices.phone) }
        devices.phone.connect(pc)
        awaitCondition {
            isConnected(devices.pc) && isConnected(devices.phone) &&
                pc in devices.phone.state.value.remotePeers
        }
        assertTrue(
            devices.pcStore
                .trustedDevices()
                .single()
                .alwaysAllowControl,
        )
        assertTrue(
            devices.phone.state.value.remoteSessions
                .isEmpty(),
            "Reconnect must not start control on its own",
        )
        devices.phone.requestRemote(pc, RemoteFeature.Control)
        devices.phone.awaitRemotePhase(RemotePhase.Active)
    }

    private fun verifyRevocationClearsPermission(devices: ConnectionFixture) {
        val phone = devices.phoneStore.id
        devices.pc.setAlwaysAllowControl(phone, false)
        awaitCondition {
            devices.pc.state.value.trustedDevices.any {
                it.identity.id == phone &&
                    it.alwaysAllowControl == false
            }
        }
        devices.phone.awaitNoRemoteSessions()
        assertFalse(
            devices.pcStore
                .trustedDevices()
                .single()
                .alwaysAllowControl,
        )
        devices.requestConsent(RemoteFeature.Control)
        devices.pc.setAlwaysAllowControl(phone, true)
        awaitCondition {
            devices.pc.state.value.trustedDevices
                .any { it.identity.id == phone && it.alwaysAllowControl == true }
        }
        devices.pc.revoke(phone)
        awaitCondition {
            devices.phoneStore.trustedDevices().isEmpty() &&
                devices.pcStore.trustedDevices().isEmpty()
        }
        awaitCondition { !isConnected(devices.phone) && !isConnected(devices.pc) }
        devices.pair()
        assertFalse(
            devices.pcStore
                .trustedDevices()
                .single()
                .alwaysAllowControl,
        )
    }

    @Test
    fun revokingReleasesHeldInputBeforeWaitingForABusySocketWriter() {
        val held =
            java.util.concurrent.atomic
                .AtomicBoolean()
        val releases =
            java.util.concurrent.atomic
                .AtomicInteger()
        ConnectionFixture(
            pcInput =
                object : PcInput {
                    override fun apply(input: RemoteInput) {
                        if (input.kind == InputKind.DragStart) held.set(true)
                    }

                    override fun release() {
                        held.set(false)
                        releases.incrementAndGet()
                    }
                },
        ).use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            devices.requestConsent(RemoteFeature.Control)
            devices.approveRemote(RemoteFeature.Control)
            devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.DragStart))
            awaitCondition { held.get() }
            // Occupy the same write lock as a stalled transfer without changing the controller API.
            val runtime =
                Controller::class.java
                    .getDeclaredField(
                        "runtime",
                    ).apply { isAccessible = true }
                    .get(devices.pc)
            val sessions = runtime.javaClass.getDeclaredField("sessions").apply { isAccessible = true }
            val socket = (sessions.get(runtime) as Map<*, *>)[phone] as java.net.Socket
            synchronized(socket) {
                devices.pc.revoke(phone)
                val released =
                    runBlocking {
                        kotlinx.coroutines.withTimeoutOrNull(2000) {
                            while (held.get() || hasRemoteAccess(devices, phone) || !socket.isClosed) {
                                delay(10)
                            }
                            true
                        }
                    }
                assertEquals(
                    true,
                    released,
                    "Revoking must release input and close the socket even while its writer is blocked",
                )
                assertEquals(1, releases.get())
            }
            awaitCondition { !isConnected(devices.phone) }
            devices.phone.connect(pc)
            awaitCondition {
                devices.phoneStore.trustedDevices().isEmpty() && !isConnected(devices.pc) && !isConnected(devices.phone)
            }
        }
    }

    private fun hasRemoteAccess(
        devices: ConnectionFixture,
        phone: String,
    ): Boolean {
        val state = devices.pc.state.value
        return state.remoteSessions.isNotEmpty() || phone in state.remotePeers ||
            devices.pcStore.trustedDevices().isNotEmpty()
    }
}
