package application.phoneconnect.connection.gamepad

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.awaitRemotePhase
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.gamepad.GamepadControl
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.gamepad.toXboxReport
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiplayerGamepadTest {
    @Test
    fun gamepadRoutesFourApprovedPhonesIndependently() {
        val gamepads = CopyOnWriteArrayList<CapturedGamepad>()
        val buttons = listOf(GamepadControl.A, GamepadControl.B, GamepadControl.X, GamepadControl.Y)

        ConnectionFixture(pcGamepad = gamepads::openGamepad).use { devices ->
            val pcId = devices.pcStore.id
            val feature = RemoteFeature.GameMode
            val phones = mutableListOf(devices.phone)
            try {
                devices.pair()
                pairPlayers(devices, phones)
                phones.forEach { it.requestRemote(pcId, feature) }
                awaitCondition {
                    devices.pc.state.value.remoteSessions
                        .count { it.phase == RemotePhase.AwaitingConsent } ==
                        phones.size
                }
                assertTrue(gamepads.isEmpty())

                runBlocking {
                    val heartbeat = sendControllerHeartbeats(phones, pcId, buttons)
                    try {
                        phones.forEach { phone ->
                            devices.pc.approveRemote(phone.state.value.device.id, feature, true)
                            phone.awaitRemotePhase(RemotePhase.Active)
                        }
                        awaitCondition { gamepads.size == phones.size && gamepads.all { it.reports.isNotEmpty() } }
                        assertEquals(
                            4,
                            devices.pc.state.value.remoteSessions
                                .count { it.phase == RemotePhase.Active },
                        )

                        val disconnected = 1
                        devices.pc.stopRemote(
                            phones[disconnected]
                                .state.value.device.id,
                            feature,
                        )
                        awaitCondition {
                            phones[disconnected]
                                .state.value.remoteSessions
                                .isEmpty()
                        }
                        assertEquals(1, gamepads[disconnected].closes.get())
                        assertRemainingPlayers(devices, gamepads, buttons, disconnected)
                    } finally {
                        heartbeat.cancel()
                    }
                }
            } finally {
                phones.drop(1).forEach(Controller::close)
            }
        }
    }

    private fun assertRemainingPlayers(
        devices: ConnectionFixture,
        gamepads: List<CapturedGamepad>,
        buttons: List<GamepadControl>,
        disconnected: Int,
    ) {
        val stillConnected = gamepads.indices - disconnected
        awaitCondition {
            devices.pc.state.value.remoteSessions.count {
                (it.gamepadUdp?.receivedHz ?: 0) > 0
            } == stillConnected.size
        }
        assertTrue(stillConnected.all { gamepads[it].closes.get() == 0 })
        gamepads.forEachIndexed { index, gamepad ->
            val expected = GamepadState(buttons = buttons[index].buttonBit).toXboxReport()
            assertTrue(
                gamepad.reports.all { it.contentEquals(expected) },
                "Reports crossed between players",
            )
        }
    }

    private fun pairPlayers(
        devices: ConnectionFixture,
        phones: MutableList<Controller>,
    ) {
        val pcId = devices.pcStore.id
        for (player in 2..4) {
            val store =
                InstallationStore(
                    File(devices.directory, "phone-$player"),
                    DevicePlatform.Android,
                    "Player $player",
                )
            val phone = Controller(store, gamepadEnabled = true)
            phones.add(phone)
            devices.pairPhone(phone)
            awaitCondition {
                pcId in phone.state.value.gamepadPeers &&
                    store.id in devices.pc.state.value.gamepadPeers
            }
        }
    }

    private fun CoroutineScope.sendControllerHeartbeats(
        phones: List<Controller>,
        pcId: String,
        buttons: List<GamepadControl>,
    ): Job =
        launch(Dispatchers.Default) {
            while (true) {
                phones.forEachIndexed { index, phone ->
                    val session =
                        phone.state.value.remoteSessions.singleOrNull {
                            it.phase ==
                                RemotePhase.Active
                        }
                    if (session != null) {
                        phone.sendGamepad(
                            pcId,
                            session.id,
                            GamepadState(buttons = buttons[index].buttonBit),
                        )
                    }
                }
                delay(80)
            }
        }
}

private class CapturedGamepad : PcGamepad {
    val reports = CopyOnWriteArrayList<ByteArray>()
    val closes = AtomicInteger()

    override fun write(report: ByteArray) {
        reports.add(report)
    }

    override fun close() {
        closes.incrementAndGet()
    }
}

private fun MutableList<CapturedGamepad>.openGamepad(): PcGamepad {
    val gamepad = CapturedGamepad()
    add(gamepad)
    return gamepad
}
