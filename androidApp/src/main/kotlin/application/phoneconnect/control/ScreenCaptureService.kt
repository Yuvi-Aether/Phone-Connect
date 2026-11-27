package application.phoneconnect.control

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import application.phoneconnect.MainActivity
import application.phoneconnect.PhoneConnectApplication
import application.phoneconnect.R
import application.phoneconnect.connection.Controller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** Each service session consumes exactly one fresh Android screen-capture consent token. */
class ScreenCaptureService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var peer: String? = null
    private var controller: Controller? = null

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null || stopping) return START_NOT_STICKY
        val current = (application as PhoneConnectApplication).startup.getOrNull()
        val recipient = intent?.getStringExtra(PEER)
        val data = intent?.getParcelableExtra<Intent>(CONSENT)
        if (current == null || recipient == null || data == null || recipient !in current.state.value.remotePeers) {
            stopSelf()
            return START_NOT_STICKY
        }
        val pending =
            current.state.value.remoteSessions
                .find { it.peerId == recipient && it.feature == RemoteFeature.Screen }
        val request = intent.getStringExtra(REQUEST)
        if ((request != null && (pending?.id != request || pending.phase != RemotePhase.AwaitingConsent)) ||
            (request == null && pending != null)
        ) {
            stopSelf()
            return START_NOT_STICKY
        }
        controller = current
        peer = recipient
        sessionId = request
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        "Phone screen sharing",
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
            val stop =
                PendingIntent.getService(
                    this,
                    0,
                    Intent(this, ScreenCaptureService::class.java).setAction(STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val open =
                PendingIntent.getActivity(
                    this,
                    1,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            val notification =
                NotificationCompat
                    .Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.ic_connection)
                    .setContentTitle("Phone screen sharing active")
                    .setContentText("Your screen is visible on your paired PC.")
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .addAction(R.drawable.ic_connection, "Stop sharing", stop)
                    .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
                )
            } else {
                startForeground(NOTIFICATION, notification)
            }
            val manager = getSystemService(MediaProjectionManager::class.java)
            val capture = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, data))
            projection = capture
            val captureThread = HandlerThread("PhoneConnectScreen").apply { start() }
            thread = captureThread
            val handler = Handler(captureThread.looper)
            capture.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        Handler(mainLooper).post { stopSelf() }
                    }

                    override fun onCapturedContentResize(
                        width: Int,
                        height: Int,
                    ) {
                        if (width > 0 && height > 0) resize(capture, width, height, handler)
                    }
                },
                handler,
            )
            val metrics = resources.displayMetrics
            val dimensions = screenSize()
            val size = captureSize(dimensions.first, dimensions.second)
            val imageReader = makeReader(size.first, size.second, handler)
            reader = imageReader
            display =
                capture.createVirtualDisplay(
                    "Phone Connect screen",
                    size.first,
                    size.second,
                    metrics.densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.surface,
                    null,
                    handler,
                )
            current.startScreen(recipient)
            sessionId =
                current.state.value.remoteSessions
                    .find {
                        it.peerId == recipient && it.feature == RemoteFeature.Screen && it.phase == RemotePhase.Active
                    }?.id
            check(sessionId != null) { "Screen sharing session expired" }
            scope.launch {
                current.state.collect { state ->
                    if (recipient !in state.remotePeers ||
                        state.remoteSessions.none {
                            it.peerId == recipient && it.id == sessionId && it.feature == RemoteFeature.Screen &&
                                it.phase == RemotePhase.Active
                        }
                    ) {
                        stopSelf()
                    }
                }
            }
        } catch (_: Exception) {
            current.reportError("Screen sharing could not start. Open Screen and approve a new capture session.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Captured-content resize callbacks are only available from Android 14.
        if (Build.VERSION.SDK_INT >= 34) return
        val capture = projection ?: return
        val handler = thread?.let { Handler(it.looper) } ?: return
        handler.post {
            if (stopping || projection !== capture) return@post
            try {
                val size = screenSize()
                resize(capture, size.first, size.second, handler)
            } catch (_: Exception) {
                Handler(mainLooper).post { stopSelf() }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val manager = getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = manager.maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val size = Point()
        manager.defaultDisplay.getRealSize(size)
        return size.x to size.y
    }

    @Synchronized
    private fun resize(
        capture: MediaProjection,
        width: Int,
        height: Int,
        handler: Handler,
    ) {
        val currentDisplay = display ?: return
        if (stopping || projection !== capture) return
        val size = captureSize(width, height)
        if (reader?.width == size.first && reader?.height == size.second) return
        try {
            val next = makeReader(size.first, size.second, handler)
            currentDisplay.resize(size.first, size.second, resources.displayMetrics.densityDpi)
            currentDisplay.surface = next.surface
            reader?.close()
            reader = next
        } catch (_: Exception) {
            Handler(mainLooper).post { stopSelf() }
        }
    }

    private fun makeReader(
        width: Int,
        height: Int,
        handler: Handler,
    ): ImageReader {
        val pacing = ScreenFramePacer()
        return ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2).apply {
            setOnImageAvailableListener({ source ->
                try {
                    source.acquireLatestImage()?.use { image ->
                        val now = SystemClock.elapsedRealtimeNanos()
                        val captureSession = sessionId
                        if (stopping || captureSession == null || !pacing.shouldCapture(now)) return@use
                        val plane = image.planes[0]
                        check(plane.pixelStride == 4)
                        val pixels = ByteBuffer.allocate(width * height * 4)
                        val row = ByteArray(width * 4)
                        repeat(height) { y ->
                            plane.buffer.position(y * plane.rowStride)
                            plane.buffer.get(row)
                            pixels.put(row)
                        }
                        pixels.flip()
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        try {
                            bitmap.copyPixelsFromBuffer(pixels)
                            val bytes = ByteArrayOutputStream()
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 65, bytes)
                            peer?.let {
                                controller?.sendScreenFrame(
                                    it,
                                    bytes.toByteArray(),
                                    captureSession,
                                )
                            }
                        } finally {
                            bitmap.recycle()
                        }
                        pacing.encoded(now, SystemClock.elapsedRealtimeNanos())
                    }
                } catch (_: IllegalStateException) {
                    // ImageReader can close while a resize or system stop is in flight.
                } catch (_: Exception) {
                    Handler(mainLooper).post { stopSelf() }
                }
            }, handler)
        }
    }

    override fun onDestroy() {
        synchronized(this) {
            stopping = true
            display?.release()
            display = null
            reader?.close()
            reader = null
            projection?.stop()
            projection = null
        }
        thread?.quitSafely()
        peer?.let { id ->
            if (controller?.state?.value?.remoteSessions?.any {
                    it.peerId == id && it.id == sessionId && it.feature == RemoteFeature.Screen
                } == true
            ) {
                controller?.stopRemote(id, RemoteFeature.Screen)
            }
        }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "screen_sharing"
        private const val NOTIFICATION = 1002
        private const val PEER = "peer"
        private const val CONSENT = "consent"
        private const val REQUEST = "request"
        private const val STOP = "stop"

        internal fun captureSize(
            width: Int,
            height: Int,
        ): Pair<Int, Int> {
            val scale = minOf(1.0, 960.0 / maxOf(width, height))
            return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
        }

        fun start(
            context: Context,
            peer: String,
            consent: Intent,
            request: String?,
        ) {
            val intent =
                Intent(context, ScreenCaptureService::class.java)
                    .putExtra(PEER, peer)
                    .putExtra(CONSENT, consent)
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
