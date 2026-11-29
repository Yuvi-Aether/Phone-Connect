package application.phoneconnect.control

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.WindowManager
import application.phoneconnect.capture.CaptureReader

internal class ScreenCapture(
    private val service: Service,
    private val currentSession: () -> String?,
    private val send: (ByteArray, String) -> Unit,
) {
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: CaptureReader? = null
    private var thread: HandlerThread? = null

    @Volatile
    private var stopping = false

    fun start(consent: Intent) {
        val manager = service.getSystemService(MediaProjectionManager::class.java)
        val capture = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, consent))
        projection = capture
        val captureThread = HandlerThread("PhoneConnectScreen").apply { start() }
        thread = captureThread
        val handler = Handler(captureThread.looper)
        capture.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    requestStop()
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
        val dimensions = screenSize()
        val size = ScreenCaptureService.captureSize(dimensions.first, dimensions.second)
        reader = makeReader(size.first, size.second, handler)
        display =
            capture.createVirtualDisplay(
                "Phone Connect screen",
                size.first,
                size.second,
                service.resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                checkNotNull(reader).surface,
                null,
                handler,
            )
    }

    fun onConfigurationChanged() {
        // Captured-content resize callbacks are only available from Android 14.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val capture = projection
            val worker = thread
            if (capture != null && worker != null) {
                val handler = Handler(worker.looper)
                handler.post {
                    if (stopping || projection !== capture) return@post
                    try {
                        val size = screenSize()
                        resize(capture, size.first, size.second, handler)
                    } catch (_: Exception) {
                        requestStop()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun screenSize(): Pair<Int, Int> {
        val manager = service.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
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
        val size = ScreenCaptureService.captureSize(width, height)
        if (reader?.width != size.first || reader?.height != size.second) {
            val previous = reader
            try {
                reader = makeReader(size.first, size.second, handler)
                currentDisplay.resize(size.first, size.second, service.resources.displayMetrics.densityDpi)
                currentDisplay.surface = checkNotNull(reader).surface
                previous?.close()
            } catch (_: Exception) {
                runCatching { reader?.takeIf { it !== previous }?.close() }
                reader = previous
                requestStop()
            }
        }
    }

    private fun makeReader(
        width: Int,
        height: Int,
        handler: Handler,
    ): CaptureReader {
        val pacing = ScreenFramePacer()
        return CaptureReader(width, height, PixelFormat.RGBA_8888, handler) { source ->
            try {
                source.acquireLatestImage()?.use { image ->
                    val now = SystemClock.elapsedRealtimeNanos()
                    val session = currentSession()
                    if (stopping || session == null || !pacing.shouldCapture(now)) return@use
                    send(screenJpeg(image, width, height), session)
                    pacing.encoded(now, SystemClock.elapsedRealtimeNanos())
                }
            } catch (_: IllegalStateException) {
                // ImageReader can close while a resize or system stop is in flight.
            } catch (_: Exception) {
                requestStop()
            }
        }
    }

    private fun requestStop() {
        Handler(service.mainLooper).post { service.stopSelf() }
    }

    fun close() {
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
    }
}
