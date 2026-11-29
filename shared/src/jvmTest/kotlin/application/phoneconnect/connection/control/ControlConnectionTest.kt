package application.phoneconnect.connection.control

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.awaitNoRemoteSessions
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyRemoteSession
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
import kotlin.test.assertTrue

class ControlConnectionTest {
    @Test
    fun controlRequiresApprovalAndStopAndDisconnectReleaseInput() {
        val events = java.util.concurrent.CopyOnWriteArrayList<RemoteInput>()
        val releases =
            java.util.concurrent.atomic
                .AtomicInteger()
        val input =
            object : PcInput {
                override fun apply(input: RemoteInput) {
                    events.add(input)
                }

                override fun release() {
                    releases.incrementAndGet()
                }
            }
        ConnectionFixture(pcInput = input).use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.Move, 4, 3))
            assertTrue(events.isEmpty())
            devices.requestConsent(RemoteFeature.Control)
            devices.phone.sendRemoteInput(pc, RemoteInput(InputKind.Click))
            assertTrue(events.isEmpty())
            devices.pc.approveRemote(phone, RemoteFeature.Control, false)
            devices.phone.awaitNoRemoteSessions()
            devices.requestConsent(RemoteFeature.Control)
            devices.approveRemote(RemoteFeature.Control)
            val move = RemoteInput(InputKind.Move, 10, -5)
            val scroll = RemoteInput(InputKind.Scroll, 1, -2)
            val text = RemoteInput(InputKind.Text, text = "Hello 世界")
            val edit = RemoteInput(InputKind.TextEdit, 2, text = "lo\n")
            listOf(move, scroll, text, edit).forEach { devices.phone.sendRemoteInput(pc, it) }
            awaitCondition { events.size == 4 }
            assertEquals(listOf(move, scroll, text, edit), events.toList())
            devices.pc.stopRemote(phone, RemoteFeature.Control)
            devices.phone.awaitNoRemoteSessions()
            assertEquals(1, releases.get())
            devices.phone.sendRemoteInput(pc, move)
            assertEquals(4, events.size)
            devices.requestConsent(RemoteFeature.Control)
            devices.approveRemote(RemoteFeature.Control)
            devices.phone.disconnect(pc)
            awaitCondition {
                releases.get() == 2 &&
                    devices.pc.state.value.remoteSessions
                        .isEmpty()
            }
        }
    }

    @Test
    fun highRateTouchpadInputPreservesMovementAndButtonOrder() {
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
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            devices.requestConsent(RemoteFeature.Control)
            devices.approveRemote(RemoteFeature.Control)
            val expected = mutableListOf(RemoteInput(InputKind.DragStart))
            devices.phone.sendRemoteInput(pc, expected.single())
            sendMovementBurst(devices.phone, pc, expected)
            listOf(RemoteInput(InputKind.DragEnd), RemoteInput(InputKind.Click)).forEach { input ->
                expected.add(input)
                devices.phone.sendRemoteInput(pc, input)
            }
            awaitCondition { events.size == expected.size }
            assertEquals(expected, events.toList())
            assertEquals(0, events.sumOf { if (it.kind == InputKind.Move) it.x else 0 })
            assertEquals(240, events.sumOf { if (it.kind == InputKind.Move) it.y else 0 })
            assertTrue(
                devices.phone.state.value.remoteSessions
                    .any { it.phase == RemotePhase.Active },
            )
        }
    }

    @Test
    fun onlyOnePhoneCanControlThePcAndStoppingAllowsAnother() {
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
            val first = devices.phoneStore.id
            devices.phone.requestRemote(pc, RemoteFeature.Control)
            awaitCondition {
                devices.pc.state.value.remoteSessions
                    .any { it.phase == RemotePhase.AwaitingConsent }
            }
            devices.pc.approveRemote(first, RemoteFeature.Control, true)
            awaitCondition {
                devices.phone.state.value.remoteSessions
                    .any { it.phase == RemotePhase.Active }
            }
            val secondStore =
                InstallationStore(
                    File(devices.directory, "second"),
                    DevicePlatform.Android,
                    "Second phone",
                )
            val second = Controller(secondStore)
            try {
                devices.pairPhone(second)
                awaitCondition { isConnected(second) && pc in second.state.value.remotePeers }
                devices.pc.setAlwaysAllowControl(secondStore.id, true)
                awaitCondition {
                    devices.pc.state.value.trustedDevices.any {
                        it.identity.id == secondStore.id &&
                            it.alwaysAllowControl == true
                    }
                }
                second.requestRemote(pc, RemoteFeature.Control)
                awaitCondition {
                    second.state.value.message
                        ?.startsWith("Request declined.") == true
                }
                assertEquals(first, devices.pc.onlyRemoteSession.peerId)
                second.sendRemoteInput(pc, RemoteInput(InputKind.Move, 1, 1))
                assertTrue(events.isEmpty())
                devices.pc.stopRemote(first, RemoteFeature.Control)
                second.requestRemote(pc, RemoteFeature.Control)
                awaitCondition {
                    second.state.value.remoteSessions
                        .any { it.phase == RemotePhase.Active }
                }
                second.sendRemoteInput(pc, RemoteInput(InputKind.Move, 2, 3))
                awaitCondition { events.size == 1 }
            } finally {
                second.close()
            }
        }
    }

    private fun sendMovementBurst(
        phone: Controller,
        pc: String,
        expected: MutableList<RemoteInput>,
    ) {
        runBlocking {
            repeat(240) { index ->
                val move = RemoteInput(InputKind.Move, if (index < 120) 1 else -1, 1)
                expected.add(move)
                phone.sendRemoteInput(pc, move)
                // Bursts cover multiple touch samples arriving together without relying on timer precision.
                if (index % 8 == 7) delay(8)
            }
        }
    }
}
