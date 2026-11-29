package application.phoneconnect.webcam

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.pairing.PhoneConnectController
import com.sun.jna.Pointer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val NANOS_PER_SECOND = 1_000_000_000L
private const val NANOS_PER_MILLISECOND = 1_000_000L
private const val STALE_FRAME_NANOS = 2_000_000_000L
private const val FRAME_INTERVAL_NANOS = 16_666_667L

internal data class CameraStatus(
    val installed: Boolean = false,
    val active: Boolean = false,
    val message: String = "",
)

internal class VirtualCamera(
    private val controller: PhoneConnectController,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val statusValue = MutableStateFlow(CameraStatus(installed = CameraRegistration.isInstalled()))
    val status = statusValue.asStateFlow()
    private var api: CameraApi? = null
    private var handle: Pointer? = null
    private val lock = Any()
    private val black = ByteArray(WIDTH * HEIGHT * 3)
    private var previous: ByteArray? = null
    private var previousSession: String? = null
    private var lastReceived = 0L
    private var pixels = black
    private var measuredFps = 0L
    private var frames = 0L
    private var measurementStart = System.nanoTime()

    init {
        if (!status.value.installed) install()
        scope.launch { stream() }
    }

    private suspend fun stream() {
        try {
            while (true) {
                val tick = System.nanoTime()
                val state = controller.state.value
                val session =
                    state.remoteSessions.firstOrNull {
                        it.feature == RemoteFeature.Webcam && it.phase == RemotePhase.Active
                    }
                val frame = session?.let { state.webcamFrames[it.peerId] }
                synchronized(lock) { updateOutput(session, frame, tick) }
                delay(((FRAME_INTERVAL_NANOS - (System.nanoTime() - tick)) / NANOS_PER_MILLISECOND).coerceAtLeast(1))
            }
        } finally {
            synchronized(lock) { stopOutput() }
        }
    }

    private fun updateOutput(
        session: RemoteSessionState?,
        frame: ByteArray?,
        tick: Long,
    ) {
        if (previousSession != session?.id) {
            stopOutput()
            previous = null
            pixels = black
            previousSession = session?.id
            frames = 0
            measuredFps = 0
            measurementStart = tick
        }
        runCatching {
            if (frame != null && frame !== previous) {
                pixels = cameraPixels(frame)
                previous = frame
                lastReceived = System.nanoTime()
                frames++
            }
            if (session != null && frame != null && status.value.installed) {
                sendFrame()
            } else if (session == null) {
                stopOutput()
            }
        }.onFailure { error ->
            if (error !is Exception || error is CancellationException) throw error
            stopOutput()
            session?.let { controller.stopRemote(it.peerId, RemoteFeature.Webcam) }
            statusValue.value =
                status.value.copy(message = "Webcam stopped: ${error.message ?: "camera output failed"}")
        }
    }

    private fun sendFrame() {
        val library = api ?: CameraRegistration.loadLibrary().also { api = it }
        val camera =
            handle ?: checkNotNull(library.scCreateCamera(WIDTH, HEIGHT, 0f)) {
                "Camera output is already in use by another Phone Connect instance."
            }.also { handle = it }
        val elapsed = System.nanoTime() - measurementStart
        if (elapsed >= NANOS_PER_SECOND) {
            measuredFps = frames * NANOS_PER_SECOND / elapsed
            frames = 0
            measurementStart = System.nanoTime()
        }
        val stale = System.nanoTime() - lastReceived > STALE_FRAME_NANOS
        library.scSendFrame(camera, if (stale) black else pixels)
        statusValue.value =
            status.value.copy(
                active = !stale,
                message =
                    if (stale) {
                        "No recent video. Camera output cleared; check the phone connection."
                    } else {
                        "Live · $measuredFps fps · 640 × 480"
                    },
            )
    }

    fun install() {
        scope.launch {
            synchronized(lock) {
                runCatching { CameraRegistration.install() }
                    .onSuccess { statusValue.value = CameraStatus(true, message = "Camera ready") }
                    .onFailure { error ->
                        if (error !is Exception || error is CancellationException) throw error
                        statusValue.value =
                            status.value.copy(
                                installed = CameraRegistration.isInstalled(),
                                message = "Camera installation failed: ${error.message}",
                            )
                    }
            }
        }
    }

    private fun stopOutput() {
        handle?.let { camera ->
            api?.scSendFrame(camera, black)
            api?.scDeleteCamera(camera)
            handle = null
            statusValue.value = status.value.copy(active = false, message = "Camera stopped · Output cleared")
        }
    }

    override fun close() {
        scope.cancel()
        synchronized(lock) {
            stopOutput()
            runCatching { CameraRegistration.remove() }
        }
    }

    companion object {
        const val WIDTH = 640
        const val HEIGHT = 480
    }
}
