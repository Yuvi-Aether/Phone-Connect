package application.phoneconnect.webcam

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.os.Handler
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import android.view.WindowManager
import application.phoneconnect.capture.CaptureReader
import java.io.ByteArrayOutputStream

private const val FRAME_CAPTURE_MARGIN_NANOS = 800_000_000L
private const val CAMERA_JPEG_QUALITY = 75

internal fun cameraFrames(
    size: Size,
    fps: Int,
    handler: Handler,
    isCurrent: () -> Boolean,
    onFrame: (Image) -> Unit,
    onFailure: () -> Unit,
): CaptureReader {
    var last = 0L
    return CaptureReader(size.width, size.height, ImageFormat.YUV_420_888, handler) { source ->
        if (isCurrent()) {
            try {
                source.acquireLatestImage()?.use { image ->
                    val now = SystemClock.elapsedRealtimeNanos()
                    if (!isCurrent() || now - last < FRAME_CAPTURE_MARGIN_NANOS / fps) return@use
                    last = now
                    onFrame(image)
                }
            } catch (_: Exception) {
                if (isCurrent()) onFailure()
            }
        }
    }
}

@Suppress("DEPRECATION")
internal fun cameraJpeg(
    context: Context,
    image: Image,
    sensorOrientation: Int,
    front: Boolean,
    mirrored: Boolean,
): ByteArray {
    val packed =
        packNv21(
            image.width,
            image.height,
            image.planes.map { it.buffer },
            image.planes.map { it.rowStride }.toIntArray(),
            image.planes.map { it.pixelStride }.toIntArray(),
        )
    val rotation =
        when (context.getSystemService(WindowManager::class.java).defaultDisplay.rotation) {
            Surface.ROTATION_90 -> QUARTER_TURN_DEGREES
            Surface.ROTATION_180 -> HALF_TURN_DEGREES
            Surface.ROTATION_270 -> THREE_QUARTER_TURN_DEGREES
            else -> 0
        }
    val degrees = (sensorOrientation + (if (front) rotation else -rotation) + FULL_TURN_DEGREES) % FULL_TURN_DEGREES
    val data = rotateNv21(packed, image.width, image.height, degrees)
    val rotated = degrees == QUARTER_TURN_DEGREES || degrees == THREE_QUARTER_TURN_DEGREES
    val width = if (rotated) image.height else image.width
    val height = if (rotated) image.width else image.height
    if (mirrored) mirrorNv21(data, width, height)
    return ByteArrayOutputStream().use { jpeg ->
        check(
            YuvImage(data, ImageFormat.NV21, width, height, null).compressToJpeg(
                Rect(0, 0, width, height),
                CAMERA_JPEG_QUALITY,
                jpeg,
            ),
        )
        jpeg.toByteArray()
    }
}
