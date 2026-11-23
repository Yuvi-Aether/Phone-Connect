package application.phoneconnect.control.transport

import application.phoneconnect.connection.readBlock
import application.phoneconnect.connection.writeBlock
import application.phoneconnect.control.InputKind
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DevicePlatform
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
    private val frameReceived: (ByteArray) -> Unit,
    private val canControlAutomatically: () -> Boolean,
    private val claimInput: () -> Boolean,
    private val releaseInput: () -> Unit,
    private val applyInput: (RemoteInput) -> Unit,
    private val report: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.IO)
    private val states = mutableMapOf<RemoteFeature, RemoteSessionState>()
    private val commands = Channel<DataOutputStream.() -> Unit>(64)
    private val inputQueue = Channel<Pair<String, RemoteInput>>(64)
    private val frames = Channel<Pair<String, ByteArray>>(Channel.CONFLATED)
    @Volatile private var closed = false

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
    private fun active(feature: RemoteFeature) = states[feature]?.takeIf { it.phase == RemotePhase.Active }

    private fun update(feature: RemoteFeature, state: RemoteSessionState?) {
        if (state == null) states.remove(feature) else states[feature] = state
        publish(feature, state)
    }

    @Synchronized
    fun request(feature: RemoteFeature) {
        if (closed || states.containsKey(feature)) return
        if ((feature == RemoteFeature.Control) != (platform == DevicePlatform.Android)) return
        val state = RemoteSessionState(peerId, feature, UUID.randomUUID().toString(), RemotePhase.Requesting)
        update(feature, state)
        enqueue {
            writeUTF("REMOTE_REQUEST")
            writeUTF(feature.name)
            writeUTF(state.id)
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
        val accepted = approve && (feature != RemoteFeature.Control || claimInput())
        if (accepted) update(feature, state.copy(phase = RemotePhase.Active)) else update(feature, null)
        enqueue {
            writeUTF(if (accepted) "REMOTE_ACCEPT" else "REMOTE_REJECT")
            writeUTF(feature.name)
            writeUTF(state.id)
        }
        if (approve && !accepted) report("Another phone is controlling this PC. Stop that session first.")
    }

    @Synchronized
    fun startScreen() {
        if (closed || platform != DevicePlatform.Android) return
        val state = states[RemoteFeature.Screen]
        if (state?.phase == RemotePhase.AwaitingConsent) {
            approve(RemoteFeature.Screen, true)
        } else if (state == null) {
            val offer = RemoteSessionState(peerId, RemoteFeature.Screen, UUID.randomUUID().toString(), RemotePhase.Active)
            update(RemoteFeature.Screen, offer)
            enqueue {
                writeUTF("SCREEN_START")
                writeUTF(offer.id)
            }
        }
    }

    @Synchronized
    fun stop(feature: RemoteFeature) {
        val state = states[feature] ?: return
        if (feature == RemoteFeature.Control && platform == DevicePlatform.Windows) releaseInput()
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

    fun sendFrame(frame: ByteArray) {
        if (platform != DevicePlatform.Android || frame.size !in 1..MAX_SCREEN_BYTES) return
        val state = active(RemoteFeature.Screen) ?: return
        frames.trySend(state.id to frame)
    }

    fun handle(command: String, input: DataInputStream): Boolean {
        when (command) {
            "REMOTE_REQUEST" -> {
                val feature = RemoteFeature.valueOf(input.readUTF())
                val id = readId(input)
                require((feature == RemoteFeature.Control) == (platform == DevicePlatform.Windows))
                synchronized(this) {
                    if (closed) return true
                    if (states.containsKey(feature)) {
                        enqueue {
                            writeUTF("REMOTE_REJECT")
                            writeUTF(feature.name)
                            writeUTF(id)
                        }
                    } else {
                        update(feature, RemoteSessionState(peerId, feature, id, RemotePhase.AwaitingConsent))
                        if (feature == RemoteFeature.Control && canControlAutomatically()) approve(feature, true)
                    }
                }
            }
            "REMOTE_ACCEPT", "REMOTE_REJECT", "REMOTE_STOP" -> {
                val feature = RemoteFeature.valueOf(input.readUTF())
                val id = readId(input)
                synchronized(this) {
                    if (closed) return true
                    val state = states[feature]
                    if (state?.id == id) {
                        if (command == "REMOTE_ACCEPT" && state.phase == RemotePhase.Requesting) {
                            update(feature, state.copy(phase = RemotePhase.Active))
                        } else if (command != "REMOTE_ACCEPT") {
                            if (feature == RemoteFeature.Control && platform == DevicePlatform.Windows) releaseInput()
                            update(feature, null)
                            if (command == "REMOTE_REJECT") report("Request declined. You can try again from ${feature.name}.")
                        }
                    }
                }
            }
            "REMOTE_INPUT" -> {
                val id = readId(input)
                val event = RemoteInput(InputKind.valueOf(input.readUTF()), input.readInt(), input.readInt(), input.readUTF())
                synchronized(this) {
                    if (closed) return true
                    if (platform == DevicePlatform.Windows && active(RemoteFeature.Control)?.id == id) {
                        try { applyInput(event) } catch (_: Exception) {
                            stop(RemoteFeature.Control)
                            report("Windows could not apply input. Control stopped.")
                        }
                    }
                }
            }
            "SCREEN_START" -> {
                val id = readId(input)
                require(platform == DevicePlatform.Windows)
                synchronized(this) {
                    if (closed) return true
                    if (states[RemoteFeature.Screen] == null) {
                        update(RemoteFeature.Screen, RemoteSessionState(peerId, RemoteFeature.Screen, id, RemotePhase.Active))
                    }
                }
            }
            "SCREEN_FRAME" -> {
                val id = readId(input)
                val frame = input.readBlock(MAX_SCREEN_BYTES)
                synchronized(this) {
                    if (!closed && platform == DevicePlatform.Windows && active(RemoteFeature.Screen)?.id == id) frameReceived(frame)
                }
            }
            else -> return false
        }
        return true
    }

    private fun readId(input: DataInputStream): String = input.readUTF().also { require(UUID.fromString(it).toString() == it) }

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
        } catch (_: Exception) { socket.close() }
    }

    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        if (platform == DevicePlatform.Windows && active(RemoteFeature.Control) != null) releaseInput()
        states.keys.toList().forEach { update(it, null) }
        commands.close()
        inputQueue.close()
        frames.close()
        scope.cancel()
    }

    companion object { const val MAX_SCREEN_BYTES = 2 * 1024 * 1024 }
}
