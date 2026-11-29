package application.phoneconnect.capture

import android.media.ImageReader
import android.os.Handler
import android.view.Surface

internal class CaptureReader(
    val width: Int,
    val height: Int,
    format: Int,
    handler: Handler,
    onAvailable: (ImageReader) -> Unit,
) {
    private val reader = ImageReader.newInstance(width, height, format, 2)
    val surface: Surface get() = reader.surface

    init {
        var listening = false
        try {
            reader.setOnImageAvailableListener(onAvailable, handler)
            listening = true
        } finally {
            if (!listening) reader.close()
        }
    }

    fun close() {
        try {
            reader.setOnImageAvailableListener(null, null)
        } finally {
            reader.close()
        }
    }
}
