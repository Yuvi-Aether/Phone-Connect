package application.phoneconnect.control.transport

import application.phoneconnect.connection.readBlock
import application.phoneconnect.connection.writeBlock
import application.phoneconnect.control.InputKind
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.gamepad.GAMEPAD_DATAGRAM_BYTES
import application.phoneconnect.gamepad.GAMEPAD_KEY_BYTES
import application.phoneconnect.gamepad.GAMEPAD_UPDATE_HZ
import application.phoneconnect.gamepad.NANOS_PER_SECOND
import application.phoneconnect.gamepad.GamepadDatagrams
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.gamepad.GamepadUdpSender
import application.phoneconnect.gamepad.GamepadUdpStatus
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.gamepad.XBOX_REPORT_BYTES
import application.phoneconnect.gamepad.isXboxReport
import application.phoneconnect.gamepad.toXboxReport
import application.phoneconnect.model.DevicePlatform
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Session IDs bind every action and frame to an authorized session. */
internal class RemoteSession(
    private val peerId: String,
    private val platform: DevicePlatform,
    private val socket: Socket,
    private val output: DataOutputStream,
    private val parent: CoroutineScope,
    private val publish: (RemoteFeature, RemoteSessionState?) -> Unit,
    private val frameReceived: (RemoteFeature, ByteArray) -> Unit,
    private val canControlAutomatically: () -> Boolean,
    private val claimInput: () -> Boolean,
    private val releaseInput: () -> Unit,
    private val applyInput: (RemoteInput) -> Unit,
    private val report: (String) -> Unit,
    val webcamEnabled: Boolean = false,
    private val claimWebcam: () -> Boolean = { true },
    private val releaseWebcam: () -> Unit = {},
    val gamepadEnabled: Boolean = false,
    private val openGamepad: (() -> PcGamepad)? = null,
    private val canGamepadAutomatically: () -> Boolean = { false },
    private val gamepadGuideEnabled: Boolean = false,
    private val gamepadUdpEnabled: Boolean = false,
) {
    private val scope =
        CoroutineScope(SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.IO)
    private val states = mutableMapOf<RemoteFeature, RemoteSessionState>()
    private val commands = Channel<DataOutputStream.() -> Unit>(64)
    private val inputQueue = Channel<Pair<String, RemoteInput>>(64)
    private val frames = Channel<Pair<String, ByteArray>>(Channel.CONFLATED)
    private val cameraFrames = Channel<Pair<String, ByteArray>>(Channel.CONFLATED)
    private val gamepadReports = Channel<Pair<String, ByteArray>>(64)
    private var gamepad: PcGamepad? = null
    private var openingGamepad: String? = null
    private var gamepadWatchdog: Job? = null
    private var lastGamepadReport = 0L
    private var gamepadDatagramSocket: DatagramSocket? = null
    private var gamepadSender: GamepadUdpSender? = null
    private var gamepadPhonePort = 0
    private var gamepadPacketCount = 0L
    private var gamepadRateWindow = 0L
    private var gamepadOutput = ByteArray(XBOX_REPORT_BYTES)

    @Volatile
    private var closed = false

    init {
        socket.tcpNoDelay = true
        scope.launch { for (write in commands) send(write) }
        scope.launch {
            for ((id, input) in inputQueue) {
                if (active(RemoteFeature.Control)?.id == id) send {
                    writeUTF("REMOTE_INPUT")
                    writeUTF(id)
                    writeUTF(input.kind.name)
                    writeInt(input.x)
                    writeInt(input.y)
                    writeUTF(input.text)
                }
            }
        }
        if (gamepadEnabled && !gamepadUdpEnabled && platform == DevicePlatform.Android) {
            scope.launch {
                for ((id, report) in gamepadReports) {
                    if (active(RemoteFeature.GameMode)?.id == id) send {
                        writeUTF("GAMEPAD_REPORT")
                        writeUTF(id)
                        write(report)
                    }
                }
            }
        }
        scope.launch {
            for ((id, frame) in cameraFrames) {
                if (active(RemoteFeature.Webcam)?.id == id) send {
                    writeUTF("WEBCAM_FRAME")
                    writeUTF(id)
                    writeBlock(frame)
                }
            }
        }
        scope.launch {
            for ((id, frame) in frames) {
                if (active(RemoteFeature.Screen)?.id == id) send {
                    writeUTF("SCREEN_FRAME")
                    writeUTF(id)
                    writeBlock(frame)
                }
            }
        }
    }

    @Synchronized
    private fun active(feature: RemoteFeature) =
        states[feature]?.takeIf { it.phase == RemotePhase.Active }

    private fun update(feature: RemoteFeature, state: RemoteSessionState?) {
        if (state == null) states.remove(feature) else states[feature] = state
        publish(feature, state)
    }

    private fun supports(feature: RemoteFeature): Boolean = when (feature) {
        RemoteFeature.Webcam -> webcamEnabled
        RemoteFeature.GameMode -> gamepadEnabled
        else -> true
    }

    @Synchronized
    fun request(feature: RemoteFeature) {
        if (closed || states.containsKey(feature)) return
        if (!supports(feature)) return
        if (feature.startsOnPhone() != (platform == DevicePlatform.Android)) return
        val port = if (feature == RemoteFeature.GameMode && gamepadUdpEnabled) {
            val datagram = try {
                openGamepadDatagrams()
            } catch (_: IOException) {
                report("Couldn't open the GameMode connection. Check your Wi-Fi and try again.")
                return
            }
            gamepadDatagramSocket = datagram
            datagram.localPort
        } else {
            null
        }
        val state = RemoteSessionState(
            peerId,
            feature,
            UUID.randomUUID().toString(),
            RemotePhase.Requesting,
            gamepadUdp = port?.let { GamepadUdpStatus() },
        )
        update(feature, state)
        enqueue {
            writeUTF("REMOTE_REQUEST")
            writeUTF(feature.name)
            writeUTF(state.id)
            if (port != null) {
                writeShort(port)
                writeShort(GAMEPAD_UPDATE_HZ)
            }
        }
        scope.launch {
            delay(60_000)
            synchronized(this@RemoteSession) {
                if (states[feature]?.id == state.id && states[feature]?.phase != RemotePhase.Active) {
                    stop(feature)
                    report("The request timed out. Try again from the ${feature.name} tab.")
                }
            }
        }
    }

    @Synchronized
    fun approve(feature: RemoteFeature, approve: Boolean) {
        val state = states[feature]?.takeIf { it.phase == RemotePhase.AwaitingConsent } ?: return
        if (feature == RemoteFeature.GameMode && approve) {
            approveGamepad(state)
            return
        }
        val accepted = approve && (feature != RemoteFeature.Control || claimInput())
        replyToRequest(state, accepted)
        if (approve && !accepted) report("Another phone is controlling this PC. Stop that session first.")
    }

    private fun replyToRequest(
        state: RemoteSessionState,
        accepted: Boolean,
        udpPort: Int = 0,
        udpKey: ByteArray? = null,
    ) {
        update(state.feature, if (accepted) state.copy(phase = RemotePhase.Active) else null)
        enqueue {
            writeUTF(if (accepted) "REMOTE_ACCEPT" else "REMOTE_REJECT")
            writeUTF(state.feature.name)
            writeUTF(state.id)
            if (udpKey != null) {
                writeShort(udpPort)
                write(udpKey)
            }
        }
    }

    private fun approveGamepad(state: RemoteSessionState) {
        if (openingGamepad != null) return
        openingGamepad = state.id
        scope.launch {
            val result = runCatching { checkNotNull(openGamepad).invoke() }
            synchronized(this@RemoteSession) {
                openingGamepad = null
                val output = result.getOrNull()
                if (closed || states[state.feature] != state) {
                    runCatching { output?.close() }
                    return@launch
                }
                if (output == null) {
                    report(result.exceptionOrNull()?.message ?: "Windows could not open the GameMode controller.")
                    replyToRequest(state, false)
                    return@launch
                }
                gamepad = output
                if (state.gamepadUdp == null) {
                    watchGamepad(state.id)
                    replyToRequest(state, true)
                } else {
                    acceptGamepadDatagrams(state)
                }
            }
        }
    }

    private fun openGamepadDatagrams() = DatagramSocket(InetSocketAddress(socket.localAddress, 0))

    private fun acceptGamepadDatagrams(state: RemoteSessionState) {
        val datagram = try {
            openGamepadDatagrams().also {
                gamepadDatagramSocket = it
                it.connect(InetSocketAddress(socket.inetAddress, gamepadPhonePort))
            }
        } catch (_: IOException) {
            closeGamepad()
            replyToRequest(state, false)
            report("Windows couldn't open the GameMode UDP connection.")
            return
        }
        // The paired TLS connection carries a fresh key only after GameMode approval.
        val key = ByteArray(GAMEPAD_KEY_BYTES).also(random::nextBytes)
        watchGamepad(state.id)
        replyToRequest(state, true, datagram.localPort, key)
        scope.launch { readGamepadDatagrams(state.id, datagram, key) }
    }

    private fun readGamepadDatagrams(id: String, datagram: DatagramSocket, key: ByteArray) {
        val reader = GamepadDatagrams(key)
        val buffer = ByteArray(GAMEPAD_DATAGRAM_BYTES + 1)
        val packet = DatagramPacket(buffer, buffer.size)
        try {
            // Open the Windows firewall's reply path to this already paired phone and port.
            datagram.send(DatagramPacket(byteArrayOf(0), 1))
            while (!datagram.isClosed) {
                packet.length = buffer.size
                datagram.receive(packet)
                val report = reader.decode(buffer, packet.length) ?: continue
                receiveGamepad(id, report, udp = true)
            }
        } catch (_: IOException) {
            failGamepadDatagrams(id, datagram)
        }
    }

    private fun startGamepadSender(state: RemoteSessionState, port: Int, key: ByteArray): Boolean {
        val datagram = checkNotNull(gamepadDatagramSocket)
        try {
            datagram.connect(InetSocketAddress(socket.inetAddress, port))
        } catch (_: IOException) {
            stop(RemoteFeature.GameMode)
            report("Couldn't reach the PC's GameMode UDP connection.")
            return false
        }
        val sender = GamepadUdpSender(datagram, key)
        gamepadSender = sender
        scope.launch {
            try {
                sender.send()
            } catch (_: IOException) {
                failGamepadDatagrams(state.id, datagram)
            }
        }
        return true
    }

    @Synchronized
    private fun failGamepadDatagrams(id: String, datagram: DatagramSocket) {
        if (gamepadDatagramSocket !== datagram || active(RemoteFeature.GameMode)?.id != id) return
        stop(RemoteFeature.GameMode)
        report("GameMode lost its UDP connection. Check your Wi-Fi and reconnect.")
    }

    private fun watchGamepad(id: String) {
        lastGamepadReport = System.nanoTime()
        gamepadRateWindow = lastGamepadReport
        gamepadPacketCount = 0
        gamepadWatchdog = scope.launch {
            while (true) {
                delay(GAMEPAD_WATCHDOG_INTERVAL_MILLIS)
                synchronized(this@RemoteSession) {
                    val state = active(RemoteFeature.GameMode)?.takeIf { it.id == id } ?: return@launch
                    val now = System.nanoTime()
                    if (now - lastGamepadReport >= NANOS_PER_SECOND) {
                        stop(RemoteFeature.GameMode)
                        report("GameMode disconnected because input stopped arriving.")
                        return@launch
                    }
                    val udp = state.gamepadUdp
                    val elapsed = now - gamepadRateWindow
                    if (udp != null && elapsed >= NANOS_PER_SECOND) {
                        val hz = (gamepadPacketCount * NANOS_PER_SECOND / elapsed).toInt()
                        gamepadRateWindow = now
                        gamepadPacketCount = 0
                        if (udp.receivedHz != hz) update(state.feature, state.copy(gamepadUdp = udp.copy(receivedHz = hz)))
                    }
                }
            }
        }
    }

    private fun closeGamepad() {
        gamepadWatchdog?.cancel()
        gamepadWatchdog = null
        gamepadDatagramSocket?.close()
        gamepadDatagramSocket = null
        gamepadSender = null
        gamepadPhonePort = 0
        gamepadOutput = ByteArray(XBOX_REPORT_BYTES)
        val output = gamepad
        gamepad = null
        runCatching { output?.close() }
    }

    @Synchronized
    fun startScreen() {
        startVideo(RemoteFeature.Screen)
    }

    @Synchronized
    fun startWebcam() {
        if (webcamEnabled) startVideo(RemoteFeature.Webcam)
    }

    private fun startVideo(feature: RemoteFeature) {
        if (closed || platform != DevicePlatform.Android) return
        val state = states[feature]
        if (state?.phase == RemotePhase.AwaitingConsent) {
            approve(feature, true)
        } else if (state == null) {
            val offer = RemoteSessionState(
                peerId, feature, UUID.randomUUID().toString(), RemotePhase.Active
            )
            update(feature, offer)
            enqueue {
                writeUTF(if (feature == RemoteFeature.Screen) "SCREEN_START" else "WEBCAM_START")
                writeUTF(offer.id)
            }
        }
    }

    @Synchronized
    fun stop(feature: RemoteFeature) {
        val state = states[feature] ?: return
        if (feature == RemoteFeature.Control && platform == DevicePlatform.Windows) releaseInput()
        if (feature == RemoteFeature.Webcam && platform == DevicePlatform.Windows) releaseWebcam()
        if (feature == RemoteFeature.GameMode) closeGamepad()
        update(feature, null)
        enqueue {
            writeUTF("REMOTE_STOP")
            writeUTF(feature.name)
            writeUTF(state.id)
        }
    }

    fun sendInput(input: RemoteInput) {
        if (platform != DevicePlatform.Android) return
        val state = active(RemoteFeature.Control) ?: return
        if (!inputQueue.trySend(state.id to input).isSuccess) {
            stop(RemoteFeature.Control)
            report("Control stopped because the connection is busy. Start again.")
        }
    }

    @Synchronized
    fun sendGamepad(
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) {
        if (platform != DevicePlatform.Android || active(RemoteFeature.GameMode)?.id != sessionId) return
        val packet = input.toXboxReport(includeGuide = gamepadGuideEnabled)
        if (gamepadUdpEnabled) {
            gamepadSender?.update(packet, suspended)
        } else if (gamepadReports.trySend(sessionId to packet).isFailure) {
            stop(RemoteFeature.GameMode)
            report("GameMode stopped because the connection is busy.")
        }
    }

    fun sendFrame(frame: ByteArray, sessionId: String) {
        if (platform != DevicePlatform.Android || frame.size !in 1..MAX_SCREEN_BYTES) return
        val state = active(RemoteFeature.Screen) ?: return
        if (state.id != sessionId) return
        frames.trySend(state.id to frame)
    }

    fun sendWebcamFrame(frame: ByteArray, sessionId: String) {
        if (!webcamEnabled || platform != DevicePlatform.Android || frame.size !in 1..MAX_SCREEN_BYTES) return
        val state = active(RemoteFeature.Webcam) ?: return
        if (state.id != sessionId) return
        cameraFrames.trySend(state.id to frame)
    }

    fun handle(command: String, input: DataInputStream): Boolean {
        when (command) {
            "REMOTE_REQUEST" -> {
                val feature = RemoteFeature.valueOf(input.readUTF())
                require(supports(feature))
                val id = readId(input)
                require(feature.startsOnPhone() == (platform == DevicePlatform.Windows))
                val port = if (feature == RemoteFeature.GameMode && gamepadUdpEnabled) input.readGamepadPort() else null
                val udp = port?.let {
                    val hz = input.readUnsignedShort()
                    require(hz == GAMEPAD_UPDATE_HZ || hz == LEGACY_GAMEPAD_UPDATE_HZ)
                    GamepadUdpStatus(hz)
                }
                synchronized(this) {
                    if (closed) return true
                    if (states.containsKey(feature)) {
                        enqueue {
                            writeUTF("REMOTE_REJECT")
                            writeUTF(feature.name)
                            writeUTF(id)
                        }
                    } else {
                        if (port != null) gamepadPhonePort = port
                        update(
                            feature,
                            RemoteSessionState(peerId, feature, id, RemotePhase.AwaitingConsent, gamepadUdp = udp)
                        )
                        val allowed =
                            when (feature) {
                                RemoteFeature.Control -> canControlAutomatically()
                                RemoteFeature.GameMode -> canGamepadAutomatically()
                                else -> false
                            }
                        if (allowed) approve(feature, true)
                    }
                }
            }

            "REMOTE_ACCEPT", "REMOTE_REJECT", "REMOTE_STOP" -> {
                val feature = RemoteFeature.valueOf(input.readUTF())
                val id = readId(input)
                val port = if (command == "REMOTE_ACCEPT" && feature == RemoteFeature.GameMode && gamepadUdpEnabled) {
                    require(platform == DevicePlatform.Android)
                    input.readGamepadPort()
                } else {
                    null
                }
                val key = port?.let { ByteArray(GAMEPAD_KEY_BYTES).also(input::readFully) }
                synchronized(this) {
                    if (closed) return true
                    val state = states[feature]
                    if (state?.id == id) {
                        if (command == "REMOTE_ACCEPT" && state.phase == RemotePhase.Requesting) {
                            if (feature == RemoteFeature.Webcam && !claimWebcam()) {
                                stop(feature)
                                report("Another phone is using the webcam. Stop that session first.")
                            } else if (port == null || startGamepadSender(state, port, checkNotNull(key))) {
                                update(feature, state.copy(phase = RemotePhase.Active))
                            }
                        } else if (command != "REMOTE_ACCEPT") {
                            if (feature == RemoteFeature.Control && platform == DevicePlatform.Windows) releaseInput()
                            if (feature == RemoteFeature.Webcam && platform == DevicePlatform.Windows) releaseWebcam()
                            if (feature == RemoteFeature.GameMode) closeGamepad()
                            update(feature, null)
                            if (command == "REMOTE_REJECT") report("Request declined. You can try again from ${feature.name}.")
                        }
                    }
                }
            }

            "GAMEPAD_REPORT" -> {
                require(gamepadEnabled && !gamepadUdpEnabled && platform == DevicePlatform.Windows)
                val id = readId(input)
                val packet = ByteArray(XBOX_REPORT_BYTES).also { input.readFully(it) }
                require(packet.isXboxReport(allowGuide = gamepadGuideEnabled))
                receiveGamepad(id, packet)
            }

            "REMOTE_INPUT" -> {
                val id = readId(input)
                val event = RemoteInput(
                    InputKind.valueOf(input.readUTF()),
                    input.readInt(),
                    input.readInt(),
                    input.readUTF()
                )
                synchronized(this) {
                    if (closed) return true
                    if (platform == DevicePlatform.Windows && active(RemoteFeature.Control)?.id == id) {
                        try {
                            applyInput(event)
                        } catch (_: Exception) {
                            stop(RemoteFeature.Control)
                            report("Windows could not apply input. Control stopped.")
                        }
                    }
                }
            }

            "SCREEN_START", "WEBCAM_START" -> {
                val feature =
                    if (command == "SCREEN_START") RemoteFeature.Screen else RemoteFeature.Webcam
                require(feature != RemoteFeature.Webcam || webcamEnabled)
                val id = readId(input)
                require(platform == DevicePlatform.Windows)
                synchronized(this) {
                    if (closed) return true
                    if (states[feature] == null) {
                        if (feature == RemoteFeature.Webcam && !claimWebcam()) {
                            enqueue {
                                writeUTF("REMOTE_REJECT")
                                writeUTF(feature.name)
                                writeUTF(id)
                            }
                        } else update(
                            feature, RemoteSessionState(peerId, feature, id, RemotePhase.Active)
                        )
                    }
                }
            }

            "SCREEN_FRAME", "WEBCAM_FRAME" -> {
                val feature =
                    if (command == "SCREEN_FRAME") RemoteFeature.Screen else RemoteFeature.Webcam
                require(feature != RemoteFeature.Webcam || webcamEnabled)
                val id = readId(input)
                val frame = input.readBlock(MAX_SCREEN_BYTES)
                synchronized(this) {
                    if (!closed && platform == DevicePlatform.Windows && active(feature)?.id == id) frameReceived(
                        feature, frame
                    )
                }
            }

            else -> return false
        }
        return true
    }

    private fun readId(input: DataInputStream): String =
        input.readUTF().also { require(UUID.fromString(it).toString() == it) }

    private fun DataInputStream.readGamepadPort(): Int =
        readUnsignedShort().also { require(it != 0) }

    @Synchronized
    private fun receiveGamepad(
        id: String,
        packet: ByteArray,
        udp: Boolean = false,
    ) {
        if (closed || active(RemoteFeature.GameMode)?.id != id) return
        lastGamepadReport = System.nanoTime()
        if (udp) {
            gamepadPacketCount++
            if (packet.contentEquals(gamepadOutput)) return
            gamepadOutput = packet
        }
        try {
            checkNotNull(gamepad).write(packet)
        } catch (_: IllegalStateException) {
            stop(RemoteFeature.GameMode)
            report("Windows could not send controller input. GameMode stopped.")
        }
    }

    private fun enqueue(write: DataOutputStream.() -> Unit) {
        if (!commands.trySend(write).isSuccess) {
            close()
            parent.launch { runCatching { socket.close() } }
            report("Remote connection is busy. Reconnect to try again.")
        }
    }

    private fun send(write: DataOutputStream.() -> Unit) {
        try {
            synchronized(socket) {
                if (!closed && !socket.isClosed) {
                    output.write()
                    output.flush()
                }
            }
        } catch (_: Exception) {
            socket.close()
        }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        if (platform == DevicePlatform.Windows && active(RemoteFeature.Control) != null) releaseInput()
        if (platform == DevicePlatform.Windows && active(RemoteFeature.Webcam) != null) releaseWebcam()
        closeGamepad()
        states.keys.toList().forEach { update(it, null) }
        commands.close()
        inputQueue.close()
        gamepadReports.close()
        frames.close()
        cameraFrames.close()
        scope.cancel()
    }

    companion object {
        const val MAX_SCREEN_BYTES = 2 * 1024 * 1024
        private const val GAMEPAD_WATCHDOG_INTERVAL_MILLIS = 250L
        private const val LEGACY_GAMEPAD_UPDATE_HZ = 120
        private val random = SecureRandom()
    }
}

private fun RemoteFeature.startsOnPhone() = this == RemoteFeature.Control || this == RemoteFeature.GameMode
