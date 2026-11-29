package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.gamepad.GamepadUdpSender
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.gamepad.XBOX_REPORT_BYTES
import application.phoneconnect.model.DevicePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramSocket
import java.net.Socket

internal class RemoteSession(
    val peerId: String,
    val platform: DevicePlatform,
    val socket: Socket,
    private val output: DataOutputStream,
    val parent: CoroutineScope,
    val host: RemoteSessionHost,
    val webcamEnabled: Boolean = false,
    val gamepadEnabled: Boolean = false,
    val openGamepad: (() -> PcGamepad)? = null,
    val gamepadGuideEnabled: Boolean = false,
    val gamepadUdpEnabled: Boolean = false,
) {
    val scope =
        CoroutineScope(SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.IO)
    val states = mutableMapOf<RemoteFeature, RemoteSessionState>()
    private val commands = Channel<DataOutputStream.() -> Unit>(64)
    val inputQueue = Channel<Pair<String, RemoteInput>>(64)
    val frames = Channel<Pair<String, ByteArray>>(Channel.CONFLATED)
    val cameraFrames = Channel<Pair<String, ByteArray>>(Channel.CONFLATED)
    val gamepadReports = Channel<Pair<String, ByteArray>>(64)
    var gamepad: PcGamepad? = null
    var openingGamepad: String? = null
    var gamepadWatchdog: Job? = null
    var lastGamepadReport = 0L
    var gamepadDatagrams: GamepadDatagramConnection? = null
    val gamepadDatagramSocket: DatagramSocket? get() = gamepadDatagrams?.socket
    var gamepadSender: GamepadUdpSender? = null
    var gamepadPhonePort = 0
    var gamepadPacketCount = 0L
    var gamepadRateWindow = 0L
    var gamepadOutput = ByteArray(XBOX_REPORT_BYTES)

    @Volatile
    var closed = false

    val consent = RemoteConsent(this)
    val gamepadControl = RemoteGamepad(this)
    val video = RemoteVideo(this)
    val control = RemoteControl(this)

    init {
        socket.tcpNoDelay = true
        scope.launch { for (write in commands) send(write) }
        scope.launch {
            for ((id, input) in inputQueue) {
                if (active(RemoteFeature.Control)?.id == id) {
                    send {
                        writeUTF("REMOTE_INPUT")
                        writeUTF(id)
                        writeUTF(input.kind.name)
                        writeInt(input.x)
                        writeInt(input.y)
                        writeUTF(input.text)
                    }
                }
            }
        }
        if (gamepadEnabled && !gamepadUdpEnabled && platform == DevicePlatform.Android) {
            scope.launch {
                for ((id, report) in gamepadReports) {
                    if (active(RemoteFeature.GameMode)?.id == id) {
                        send {
                            writeUTF("GAMEPAD_REPORT")
                            writeUTF(id)
                            write(report)
                        }
                    }
                }
            }
        }
        video.sendFrames(cameraFrames, RemoteFeature.Webcam, "WEBCAM_FRAME")
        video.sendFrames(frames, RemoteFeature.Screen, "SCREEN_FRAME")
    }

    @Synchronized
    fun active(feature: RemoteFeature) = states[feature]?.takeIf { it.phase == RemotePhase.Active }

    fun update(
        feature: RemoteFeature,
        state: RemoteSessionState?,
    ) {
        if (state == null) states.remove(feature) else states[feature] = state
        host.publish(feature, state)
    }

    fun supports(feature: RemoteFeature): Boolean =
        when (feature) {
            RemoteFeature.Webcam -> webcamEnabled
            RemoteFeature.GameMode -> gamepadEnabled
            else -> true
        }

    @Synchronized
    fun stop(feature: RemoteFeature) {
        val state = states[feature] ?: return
        release(feature)
        update(feature, null)
        enqueue {
            writeRemoteCommand("REMOTE_STOP", feature, state.id)
        }
    }

    fun release(feature: RemoteFeature) {
        if (feature == RemoteFeature.Control && platform == DevicePlatform.Windows) host.release(RemoteFeature.Control)
        if (feature == RemoteFeature.Webcam && platform == DevicePlatform.Windows) host.release(RemoteFeature.Webcam)
        if (feature == RemoteFeature.GameMode) gamepadControl.closeGamepad()
    }

    fun handle(
        command: String,
        input: DataInputStream,
    ): Boolean {
        when (command) {
            "REMOTE_REQUEST" -> consent.receiveRequest(input)
            "REMOTE_ACCEPT", "REMOTE_REJECT", "REMOTE_STOP" -> consent.receiveResponse(command, input)
            "GAMEPAD_REPORT" -> gamepadControl.receiveGamepadReport(input)
            "REMOTE_INPUT" -> control.receiveInput(input)
            "SCREEN_START", "WEBCAM_START" -> video.receiveVideoStart(command, input)
            "SCREEN_FRAME", "WEBCAM_FRAME" -> video.receiveVideoFrame(command, input)
            else -> return false
        }
        return true
    }

    fun enqueue(write: DataOutputStream.() -> Unit) {
        if (!commands.trySend(write).isSuccess) {
            close()
            parent.launch { runCatching { socket.close() } }
            host.report("Remote connection is busy. Reconnect to try again.")
        }
    }

    fun send(write: DataOutputStream.() -> Unit) {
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
        if (platform == DevicePlatform.Windows &&
            active(RemoteFeature.Control) != null
        ) {
            host.release(RemoteFeature.Control)
        }
        if (platform == DevicePlatform.Windows &&
            active(RemoteFeature.Webcam) != null
        ) {
            host.release(RemoteFeature.Webcam)
        }
        gamepadControl.closeGamepad()
        states.keys.toList().forEach { update(it, null) }
        commands.close()
        inputQueue.close()
        gamepadReports.close()
        frames.close()
        cameraFrames.close()
        scope.cancel()
    }
}
