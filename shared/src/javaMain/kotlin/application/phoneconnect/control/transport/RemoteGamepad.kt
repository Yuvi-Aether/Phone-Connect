package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.gamepad.GAMEPAD_KEY_BYTES
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.GamepadUdpSender
import application.phoneconnect.gamepad.NANOS_PER_SECOND
import application.phoneconnect.gamepad.XBOX_REPORT_BYTES
import application.phoneconnect.gamepad.isXboxReport
import application.phoneconnect.gamepad.receiveGamepadReports
import application.phoneconnect.gamepad.toXboxReport
import application.phoneconnect.model.DevicePlatform
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.security.SecureRandom

internal class RemoteGamepad(
    private val session: RemoteSession,
) {
    fun approveGamepad(state: RemoteSessionState) {
        if (session.openingGamepad != null) return
        session.openingGamepad = state.id
        session.scope.launch {
            val result = runCatching { checkNotNull(session.openGamepad).invoke() }
            synchronized(session) {
                session.openingGamepad = null
                val output = result.getOrNull()
                if (session.closed || session.states[state.feature] != state) {
                    runCatching { output?.close() }
                    return@launch
                }
                if (output == null) {
                    session.host.report(
                        result.exceptionOrNull()?.message ?: "Windows could not open the GameMode controller.",
                    )
                    session.consent.replyToRequest(state, false)
                    return@launch
                }
                session.gamepad = output
                if (state.gamepadUdp == null) {
                    watchGamepad(state.id)
                    session.consent.replyToRequest(state, true)
                } else {
                    acceptGamepadDatagrams(state)
                }
            }
        }
    }

    fun acceptGamepadDatagrams(state: RemoteSessionState) {
        try {
            session.gamepadDatagrams = GamepadDatagramConnection(session.socket)
            checkNotNull(
                session.gamepadDatagramSocket,
            ).connect(InetSocketAddress(session.socket.inetAddress, session.gamepadPhonePort))
        } catch (_: IOException) {
            closeGamepad()
            session.consent.replyToRequest(state, false)
            session.host.report("Windows couldn't open the GameMode UDP connection.")
            return
        }
        val datagram = checkNotNull(session.gamepadDatagramSocket)
        // The paired TLS connection carries a fresh key only after GameMode approval.
        val key = ByteArray(GAMEPAD_KEY_BYTES).also(random::nextBytes)
        watchGamepad(state.id)
        session.consent.replyToRequest(state, true, datagram.localPort, key)
        session.scope.launch {
            try {
                datagram.receiveGamepadReports(key) { receiveGamepad(state.id, it, udp = true) }
            } catch (_: IOException) {
                failGamepadDatagrams(state.id, datagram)
            }
        }
    }

    fun startGamepadSender(
        state: RemoteSessionState,
        port: Int,
        key: ByteArray,
    ): Boolean {
        val datagram = checkNotNull(session.gamepadDatagramSocket)
        try {
            datagram.connect(InetSocketAddress(session.socket.inetAddress, port))
        } catch (_: IOException) {
            session.stop(RemoteFeature.GameMode)
            session.host.report("Couldn't reach the PC's GameMode UDP connection.")
            return false
        }
        val sender = GamepadUdpSender(datagram, key)
        session.gamepadSender = sender
        session.scope.launch {
            try {
                sender.send()
            } catch (_: IOException) {
                failGamepadDatagrams(state.id, datagram)
            }
        }
        return true
    }

    fun failGamepadDatagrams(
        id: String,
        datagram: DatagramSocket,
    ) {
        synchronized(session) {
            if (session.gamepadDatagramSocket !== datagram || session.active(RemoteFeature.GameMode)?.id != id) return
            session.stop(RemoteFeature.GameMode)
            session.host.report("GameMode lost its UDP connection. Check your Wi-Fi and reconnect.")
        }
    }

    fun watchGamepad(id: String) {
        session.lastGamepadReport = System.nanoTime()
        session.gamepadRateWindow = session.lastGamepadReport
        session.gamepadPacketCount = 0
        session.gamepadWatchdog =
            session.scope.launch {
                while (true) {
                    delay(GAMEPAD_WATCHDOG_INTERVAL_MILLIS)
                    synchronized(session) {
                        val state = session.active(RemoteFeature.GameMode)?.takeIf { it.id == id } ?: return@launch
                        val now = System.nanoTime()
                        if (now - session.lastGamepadReport >= NANOS_PER_SECOND) {
                            session.stop(RemoteFeature.GameMode)
                            session.host.report("GameMode disconnected because input stopped arriving.")
                            return@launch
                        }
                        publishRate(state, now)
                    }
                }
            }
    }

    private fun publishRate(
        state: RemoteSessionState,
        now: Long,
    ) {
        val udp = state.gamepadUdp ?: return
        val elapsed = now - session.gamepadRateWindow
        if (elapsed < NANOS_PER_SECOND) return
        val hz = (session.gamepadPacketCount * NANOS_PER_SECOND / elapsed).toInt()
        session.gamepadRateWindow = now
        session.gamepadPacketCount = 0
        if (udp.receivedHz != hz) session.update(state.feature, state.copy(gamepadUdp = udp.copy(receivedHz = hz)))
    }

    fun closeGamepad() {
        session.gamepadWatchdog?.cancel()
        session.gamepadWatchdog = null
        session.gamepadDatagrams?.close()
        session.gamepadDatagrams = null
        session.gamepadSender = null
        session.gamepadPhonePort = 0
        session.gamepadOutput = ByteArray(XBOX_REPORT_BYTES)
        val output = session.gamepad
        session.gamepad = null
        runCatching { output?.close() }
    }

    fun sendGamepad(
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) {
        synchronized(session) {
            if (session.platform != DevicePlatform.Android ||
                session.active(RemoteFeature.GameMode)?.id != sessionId
            ) {
                return
            }
            val packet = input.toXboxReport(includeGuide = session.gamepadGuideEnabled)
            if (session.gamepadUdpEnabled) {
                session.gamepadSender?.update(packet, suspended)
            } else if (session.gamepadReports.trySend(sessionId to packet).isFailure) {
                session.stop(RemoteFeature.GameMode)
                session.host.report("GameMode stopped because the connection is busy.")
            }
        }
    }

    fun receiveGamepadReport(input: DataInputStream) {
        require(session.gamepadEnabled && !session.gamepadUdpEnabled && session.platform == DevicePlatform.Windows)
        val id = input.readSessionId()
        val packet = ByteArray(XBOX_REPORT_BYTES).also { input.readFully(it) }
        require(packet.isXboxReport(allowGuide = session.gamepadGuideEnabled))
        receiveGamepad(id, packet)
    }

    fun receiveGamepad(
        id: String,
        packet: ByteArray,
        udp: Boolean = false,
    ) {
        synchronized(session) {
            if (session.closed || session.active(RemoteFeature.GameMode)?.id != id) return
            session.lastGamepadReport = System.nanoTime()
            if (udp) {
                session.gamepadPacketCount++
                if (packet.contentEquals(session.gamepadOutput)) return
                session.gamepadOutput = packet
            }
            try {
                checkNotNull(session.gamepad).write(packet)
            } catch (_: IllegalStateException) {
                session.stop(RemoteFeature.GameMode)
                session.host.report("Windows could not session.send controller input. GameMode stopped.")
            }
        }
    }

    private val random = SecureRandom()
}
