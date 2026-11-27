package application.phoneconnect.webcam

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.Surface
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import application.phoneconnect.MainActivity
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.R
import application.phoneconnect.connection.Controller
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

class CameraService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var controller: Controller? = null
    private var peer: String? = null
    private var sessionId: String? = null
    private var thread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var capture: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var cameraOpening = false
    private var cameraClosing = false
    private var openedFront: Boolean? = null
    private var captureToken: Any? = null

    @Volatile
    private var failed = false

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (peer != null) {
            controller?.reportError("Finish stopping the current webcam before starting another camera.")
            return START_NOT_STICKY
        }
        val current = (application as PhoneConnectApplication).startup.getOrNull()
        val recipient = intent?.getStringExtra(PEER)
        val request = intent?.getStringExtra(REQUEST)
        val pending =
            current
                ?.state
                ?.value
                ?.remoteSessions
                ?.find { it.peerId == recipient && it.feature == RemoteFeature.Webcam }
        if (current == null || recipient == null || recipient !in current.state.value.webcamPeers ||
            (request != null && (pending?.id != request || pending.phase != RemotePhase.AwaitingConsent)) ||
            (request == null && pending != null)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        controller = current
        peer = recipient
        sessionId = request
        try {
            if (Build.VERSION.SDK_INT >=
                26
            ) {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(CHANNEL, "Phone webcam", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val stop =
                PendingIntent.getService(
                    this,
                    0,
                    Intent(this, CameraService::class.java).setAction(STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val open =
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val notification =
                NotificationCompat
                    .Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_connection)
                    .setContentTitle("Phone webcam active")
                    .setContentText("Your camera is shared with your paired PC.")
                    .setOngoing(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(open)
                    .addAction(R.drawable.ic_connection, "Stop webcam", stop)
                    .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA,
                )
            } else {
                startForeground(NOTIFICATION, notification)
            }
            current.startWebcam(recipient)
            sessionId =
                current.state.value.remoteSessions
                    .find { it.peerId == recipient && it.feature == RemoteFeature.Webcam }
                    ?.id
            check(sessionId != null) { "Camera session expired" }
            val worker = HandlerThread("PhoneConnectCamera").apply { start() }
            thread = worker
            current.setWebcamCamera(intent.getBooleanExtra(FRONT, true))
            val handler = Handler(worker.looper)
            handler.post { updateCamera(handler) }
            scope.launch {
                current.state
                    .map { state ->
                        state.remoteSessions.any {
                            it.peerId == recipient && it.feature == RemoteFeature.Webcam && it.id == sessionId &&
                                it.phase == RemotePhase.Active
                        } to state.webcamFrontCamera
                    }.distinctUntilChanged()
                    .collect { (active, _) ->
                        if (!active) stopSelf() else handler.post { updateCamera(handler) }
                    }
            }
        } catch (_: Exception) {
            fail()
        }
        return START_NOT_STICKY
    }

    private fun sessionActive(): Boolean =
        controller?.state?.value?.remoteSessions?.any {
            it.peerId == peer && it.id == sessionId && it.feature == RemoteFeature.Webcam &&
                it.phase == RemotePhase.Active
        } == true

    private fun isCurrent(
        token: Any,
        front: Boolean,
    ): Boolean =
        !stopping && !failed && captureToken === token && sessionActive() &&
            controller?.state?.value?.webcamFrontCamera == front

    private fun updateCamera(handler: Handler) {
        if (stopping || failed || cameraOpening || cameraClosing || !sessionActive()) return
        val front = controller?.state?.value?.webcamFrontCamera ?: return
        if (camera != null && openedFront == front) return
        controller?.setWebcamSwitchingCamera()
        try {
            if (camera != null) closeCamera() else openCamera(front, handler)
        } catch (_: Exception) {
            cameraOpening = false
            fail()
        }
    }

    @Suppress("MissingPermission", "DEPRECATION")
    private fun openCamera(
        front: Boolean,
        handler: Handler,
    ) {
        check(
            camera == null && !cameraOpening && !cameraClosing,
        ) { "Previous camera must close before opening another" }
        val manager = getSystemService(CameraManager::class.java)
        val (id, info) = cameraInfo(this, front)
        val size = cameraSize(info)
        val fps = automaticFrameRate(info)
        val sensor = info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val token = Any()
        captureToken = token
        val output = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        reader = output
        var last = 0L
        output.setOnImageAvailableListener({ source ->
            if (!isCurrent(token, front)) return@setOnImageAvailableListener
            try {
                source.acquireLatestImage()?.use { image ->
                    val now = SystemClock.elapsedRealtimeNanos()
                    if (!isCurrent(token, front) || now - last < 800_000_000L / fps) return@use
                    last = now
                    val packed =
                        packNv21(
                            image.width,
                            image.height,
                            image.planes.map { it.buffer },
                            image.planes.map { it.rowStride }.toIntArray(),
                            image.planes.map { it.pixelStride }.toIntArray(),
                        )
                    val rotation =
                        when (getSystemService(WindowManager::class.java).defaultDisplay.rotation) {
                            Surface.ROTATION_90 -> 90
                            Surface.ROTATION_180 -> 180
                            Surface.ROTATION_270 -> 270
                            else -> 0
                        }
                    val degrees = (sensor + (if (front) rotation else -rotation) + 360) % 360
                    val data = rotateNv21(packed, image.width, image.height, degrees)
                    val rotated = degrees == 90 || degrees == 270
                    val width = if (rotated) image.height else image.width
                    val height = if (rotated) image.width else image.height
                    if (controller?.state?.value?.webcamMirrored == true) {
                        mirrorNv21(
                            data,
                            width,
                            height,
                        )
                    }
                    val jpeg = ByteArrayOutputStream()
                    check(
                        YuvImage(data, ImageFormat.NV21, width, height, null).compressToJpeg(
                            Rect(
                                0,
                                0,
                                width,
                                height,
                            ),
                            75,
                            jpeg,
                        ),
                    )
                    val captureSession = sessionId
                    if (isCurrent(token, front) && captureSession != null) {
                        peer?.let {
                            controller?.sendWebcamFrame(it, jpeg.toByteArray(), captureSession)
                        }
                    }
                }
            } catch (_: Exception) {
                if (isCurrent(token, front)) fail()
            }
        }, handler)
        cameraOpening = true
        manager.openCamera(
            id,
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
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    if (!isCurrent(token, front)) {
                                        session.close()
                                        updateCamera(handler)
                                        return
                                    }
                                    capture = session
                                    try {
                                        val request =
                                            device
                                                .createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                                                .apply {
                                                    addTarget(output.surface)
                                                    set(
                                                        CaptureRequest.CONTROL_MODE,
                                                        CaptureRequest.CONTROL_MODE_AUTO,
                                                    )
                                                    val modes =
                                                        info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                                                            ?: intArrayOf()
                                                    if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in modes) {
                                                        set(
                                                            CaptureRequest.CONTROL_AF_MODE,
                                                            CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
                                                        )
                                                    }
                                                    info
                                                        .get(
                                                            CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
                                                        )?.filter { it.lower <= fps && it.upper >= fps }
                                                        ?.minWithOrNull(
                                                            compareBy({ it.upper }, { it.lower }),
                                                        )?.let {
                                                            set(
                                                                CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
                                                                it,
                                                            )
                                                        }
                                                }.build()
                                        session.setRepeatingRequest(request, null, handler)
                                        controller?.webcamCameraReady(front, fps)
                                    } catch (_: Exception) {
                                        if (isCurrent(token, front)) fail()
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    session.close()
                                    if (isCurrent(token, front)) fail()
                                }
                            },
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
                    if (stopping) thread?.quitSafely() else updateCamera(handler)
                }
            },
            handler,
        )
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
        reader?.let {
            runCatching { it.setOnImageAvailableListener(null, null) }
            runCatching { it.close() }
        }
        reader = null
        camera?.let {
            cameraClosing = true
            it.close()
        }
    }

    private fun fail() {
        if (failed || stopping) return
        failed = true
        Handler(mainLooper).post {
            controller?.reportError(
                "Camera unavailable. Check camera permission, close other camera apps, and try again.",
            )
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopping = true
        peer?.let { id ->
            if (controller?.state?.value?.remoteSessions?.any {
                    it.peerId == id && it.id == sessionId && it.feature == RemoteFeature.Webcam
                } == true
            ) {
                controller?.stopRemote(id, RemoteFeature.Webcam)
            }
        }
        scope.cancel()
        thread?.let { worker ->
            Handler(worker.looper).post {
                runCatching { closeCamera() }
                // An in-flight open must reach onOpened/onClosed before its callback thread exits.
                if (camera == null && !cameraOpening) worker.quitSafely()
            }
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "phone_connect_webcam"
        private const val NOTIFICATION = 1003
        private const val STOP = "stop_webcam"
        private const val PEER = "peer"
        private const val REQUEST = "request"
        private const val FRONT = "front"

        fun start(
            context: Context,
            peer: String,
            front: Boolean,
            request: String?,
        ) {
            val intent =
                Intent(context, CameraService::class.java)
                    .putExtra(PEER, peer)
                    .putExtra(FRONT, front)
                    .putExtra(REQUEST, request)
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(intent)
            } else {
                context.startService(
                    intent,
                )
            }
        }
    }
}
