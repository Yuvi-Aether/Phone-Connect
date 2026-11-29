package application.phoneconnect.connection.gamepad

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.awaitRemotePhase
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyRemoteSession
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.gamepad.GamepadControl
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.gamepad.toXboxReport
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GamepadConnectionTest {
    @Test
    fun gamepadRequiresConsentAndRemovesTheControllerWhenReportsStop() {
        val opened = AtomicInteger()
        val closed = AtomicInteger()
        val reports = CopyOnWriteArrayList<ByteArray>()
        val neutral = GamepadState()
        val pressed =
            neutral.copy(
                buttons = GamepadControl.A.buttonBit or GamepadControl.Guide.buttonBit,
                rightTrigger = 1f,
            )

        fun openGamepad(): PcGamepad {
            opened.incrementAndGet()
            return object : PcGamepad {
                override fun write(report: ByteArray) {
                    reports.add(report)
                }

                override fun close() {
                    closed.incrementAndGet()
                }
            }
        }
        ConnectionFixture(pcGamepad = ::openGamepad).use { devices ->
            val pc = devices.pcStore.id
            devices.pair()
            assertTrue(pc in devices.phone.state.value.gamepadPeers)
            devices.requestConsent(RemoteFeature.GameMode)
            val id =
                devices.phone.onlyRemoteSession.id
            devices.phone.sendGamepad(pc, id, pressed)
            assertEquals(0, opened.get())
            devices.approveRemote(RemoteFeature.GameMode)
            assertEquals(
                250,
                devices.pc.onlyRemoteSession.gamepadUdp
                    ?.targetHz,
            )
            devices.phone.sendGamepad(pc, id, pressed)
            awaitCondition { reports.isNotEmpty() }
            devices.phone.sendGamepad(pc, id, neutral, suspended = true)
            awaitCondition { reports.size == 2 }
            assertContentEquals(pressed.toXboxReport(), reports[0])
            assertEquals(0x14, reports[0][1].toInt())
            assertContentEquals(neutral.toXboxReport(), reports[1])
            runBlocking {
                repeat(16) {
                    devices.phone.sendGamepad(pc, id, neutral, suspended = true)
                    delay(80)
                }
            }
            assertEquals(0, closed.get())
            assertEquals(
                RemotePhase.Active,
                devices.pc.onlyRemoteSession.phase,
            )
            awaitCondition {
                closed.get() == 1 &&
                    devices.phone.state.value.remoteSessions
                        .isEmpty()
            }
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }

    @Test
    fun gamepadPermissionCanBeRememberedForAReconnectingPhoneAndRevoked() {
        fun openGamepad(): PcGamepad =
            object : PcGamepad {
                override fun write(report: ByteArray) = Unit

                override fun close() = Unit
            }
        ConnectionFixture(pcGamepad = ::openGamepad).use { devices ->
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            val feature = RemoteFeature.GameMode

            fun requestConsent() {
                devices.requestConsent(feature)
            }

            fun awaitActive() {
                devices.phone.awaitRemotePhase(RemotePhase.Active)
            }

            fun awaitStopped() {
                awaitCondition {
                    devices.phone.state.value.remoteSessions
                        .isEmpty() &&
                        devices.pc.state.value.remoteSessions
                            .isEmpty()
                }
            }

            devices.pair()
            devices.pc.setAlwaysAllowControl(phone, true)
            awaitCondition {
                devices.pcStore
                    .trustedDevices()
                    .single()
                    .alwaysAllowControl
            }
            requestConsent()
            devices.pc.approveRemote(phone, feature, true)
            awaitActive()
            assertFalse(
                devices.pcStore
                    .trustedDevices()
                    .single()
                    .alwaysAllowGamepad,
            )
            devices.phone.stopRemote(pc, feature)
            awaitStopped()

            requestConsent()
            devices.pc.setAlwaysAllowGamepad(phone, true)
            awaitActive()
            assertTrue(
                devices.pcStore
                    .trustedDevices()
                    .single()
                    .alwaysAllowGamepad,
            )
            devices.phone.disconnect(pc)
            awaitCondition { !isConnected(devices.pc) && !isConnected(devices.phone) }
            devices.phone.connect(pc)
            awaitCondition { isConnected(devices.pc) && pc in devices.phone.state.value.gamepadPeers }
            devices.phone.requestRemote(pc, feature)
            awaitActive()

            devices.pc.setAlwaysAllowGamepad(phone, false)
            awaitStopped()
            val paired = devices.pcStore.trustedDevices().single()
            assertFalse(paired.alwaysAllowGamepad)
            assertTrue(paired.alwaysAllowControl)
            requestConsent()
        }
    }

    @Test
    fun gamepadPhoneKeepsCompatibilityWithAnOlderPc() {
        ConnectionFixture(phoneGamepad = true).use { devices ->
            devices.pair()
            assertTrue(devices.pcStore.id in devices.phone.state.value.remotePeers)
            assertTrue(
                devices.phone.state.value.gamepadPeers
                    .isEmpty(),
            )
        }
    }
}
