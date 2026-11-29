package application.phoneconnect.control

import android.graphics.Bitmap
import android.media.Image
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

private const val RGBA_PIXEL_BYTES = 4
private const val SCREEN_JPEG_QUALITY = 65

internal fun screenJpeg(
    image: Image,
    width: Int,
    height: Int,
): ByteArray {
    val plane = image.planes[0]
    check(plane.pixelStride == RGBA_PIXEL_BYTES)
    val pixels = ByteBuffer.allocate(width * height * RGBA_PIXEL_BYTES)
    val row = ByteArray(width * RGBA_PIXEL_BYTES)
    repeat(height) { y ->
        plane.buffer.position(y * plane.rowStride)
        plane.buffer.get(row)
        pixels.put(row)
    }
    pixels.flip()
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    return try {
        bitmap.copyPixelsFromBuffer(pixels)
        ByteArrayOutputStream().use { bytes ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, SCREEN_JPEG_QUALITY, bytes)
            bytes.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}
