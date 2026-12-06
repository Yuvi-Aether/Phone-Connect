package application.phoneconnect.webcam

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.view.WindowManager
import application.phoneconnect.capture.CaptureReader
import application.phoneconnect.connection.Controller
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.isRemoteSessionActive

internal class CameraCapture(
    private val context: Context,
    private val controller: Controller,
    private val peer: String,
    private val sessionId: String,
    private val onFailure: () -> Unit,
) {
    @Suppress("DEPRECATION")
    private val display = context.getSystemService(WindowManager::class.java).defaultDisplay
    private val power = context.getSystemService(PowerManager::class.java)
    private val rotation = CameraRotation(display.rotation)
    private var thread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var capture: CameraCaptureSession? = null
    private var frames: CaptureReader? = null
    private var cameraOpening = false
    private var cameraClosing = false
    private var openedFront: Boolean? = null
    private var captureToken: Any? = null

    @Volatile
    private var failed = false

    @Volatile
    private var stopping = false

    private val running: Boolean
        get() =
            !stopping && !failed &&
                controller.state.value.isRemoteSessionActive(peer, RemoteFeature.Webcam, sessionId)

    fun start() {
        thread = HandlerThread("PhoneConnectCamera").apply { start() }
        refresh()
    }

    fun refresh() {
        thread?.let { worker -> Handler(worker.looper).post { updateCamera() } }
    }

    private fun updateCamera() {
        if (!running || cameraOpening || cameraClosing) return
        val front = controller.state.value.webcamFrontCamera
        if (camera == null || openedFront != front) {
            controller.setWebcamSwitchingCamera()
            try {
                if (camera != null) closeCamera() else openCamera(front)
            } catch (_: Exception) {
                cameraOpening = false
                fail()
            }
        }
    }

    private fun isCurrent(
        token: Any,
        front: Boolean,
    ): Boolean = running && captureToken === token && controller.state.value.webcamFrontCamera == front

    @Suppress("MissingPermission")
    private fun openCamera(front: Boolean) {
        check(camera == null && !cameraOpening && !cameraClosing) {
            "Previous camera must close before opening another"
        }
        val manager = context.getSystemService(CameraManager::class.java)
        val (id, info) = cameraInfo(context, front)
        val size = cameraSize(info)
        val fps = automaticFrameRate(info, size)
        val sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val handler = Handler(checkNotNull(thread).looper)
        val token = Any()
        captureToken = token
        frames =
            cameraFrames(
                size,
                fps,
                handler,
                { isCurrent(token, front) },
                { image ->
                    val displayRotation = rotation.update(display.rotation, power.isInteractive)
                    val jpeg = cameraJpeg(displayRotation, image, sensor, front, controller.state.value.webcamMirrored)
                    if (isCurrent(token, front)) controller.sendWebcamFrame(peer, jpeg, sessionId)
                },
                ::fail,
            )
        cameraOpening = true
        manager.openCamera(id, deviceCallback(token, front, info, checkNotNull(frames), fps, handler), handler)
    }

    @Suppress("DEPRECATION")
    private fun deviceCallback(
        token: Any,
        front: Boolean,
        info: CameraCharacteristics,
        output: CaptureReader,
        fps: Int,
        handler: Handler,
    ): CameraDevice.StateCallback =
        object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                cameraOpening = false
                camera = device
                openedFront = front
                if (!isCurrent(token, front)) {
                    closeCamera()
                    return
                }
                try {
                    device.createCaptureSession(
                        listOf(output.surface),
                        sessionCallback(device, token, front, info, output, fps, handler),
                        handler,
                    )
                } catch (_: Exception) {
                    if (isCurrent(token, front)) fail()
                }
            }

            override fun onDisconnected(device: CameraDevice) {
                cameraUnavailable(device, token)
            }

            override fun onError(
                device: CameraDevice,
                error: Int,
            ) {
                cameraUnavailable(device, token)
            }

            override fun onClosed(device: CameraDevice) {
                if (camera !== device) return
                camera = null
                openedFront = null
                cameraClosing = false
                if (stopping) thread?.quitSafely() else updateCamera()
            }
        }

    private fun sessionCallback(
        device: CameraDevice,
        token: Any,
        front: Boolean,
        info: CameraCharacteristics,
        output: CaptureReader,
        fps: Int,
        handler: Handler,
    ): CameraCaptureSession.StateCallback =
        object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!isCurrent(token, front)) {
                    session.close()
                    updateCamera()
                    return
                }
                capture = session
                try {
                    session.setRepeatingRequest(
                        recordingRequest(device, output.surface, info, fps),
                        null,
                        handler,
                    )
                    controller.webcamCameraReady(front, fps)
                } catch (_: Exception) {
                    if (isCurrent(token, front)) fail()
                }
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                if (isCurrent(token, front)) fail()
            }
        }

    private fun cameraUnavailable(
        device: CameraDevice,
        token: Any,
    ) {
        if (captureToken === token) {
            cameraOpening = false
            camera = device
            closeCamera()
            if (!stopping) fail()
        } else {
            device.close()
        }
    }

    private fun closeCamera() {
        captureToken = null
        runCatching { capture?.close() }
        capture = null
        runCatching { frames?.close() }
        frames = null
        camera?.let {
            cameraClosing = true
            it.close()
        }
    }

    private fun fail() {
        if (failed || stopping) return
        failed = true
        onFailure()
    }

    fun close() {
        stopping = true
        thread?.let { worker ->
            Handler(worker.looper).post {
                runCatching { closeCamera() }
                // An in-flight open must reach onOpened/onClosed before its callback thread exits.
                if (camera == null && !cameraOpening) worker.quitSafely()
            }
        }
    }
}
