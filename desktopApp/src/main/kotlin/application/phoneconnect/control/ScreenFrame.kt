package application.phoneconnect.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
internal fun screenFrame(
    frame: ByteArray?, decode: suspend (ByteArray) -> ImageBitmap? = ::decodeScreenFrame
): ImageBitmap? {
    val latestFrame by rememberUpdatedState(frame)
    val bitmap by produceState<ImageBitmap?>(null) {
        // Finish each decode; retain only the newest waiting frame when decoding falls behind.
        snapshotFlow { latestFrame }.conflate().collect { bytes ->
            if (bytes == null) value = null
            else decode(bytes)?.let { value = it }
        }
    }
    return bitmap
}

internal suspend fun decodeScreenFrame(frame: ByteArray): ImageBitmap? =
    withContext(Dispatchers.IO) {
        runCatching {
            MemoryCacheImageInputStream(ByteArrayInputStream(frame)).use { source ->
                val readers = ImageIO.getImageReaders(source)
                check(readers.hasNext())
                val reader = readers.next()
                try {
                    reader.input = source
                    check(reader.getWidth(0) in 1..1920 && reader.getHeight(0) in 1..1920)
                } finally {
                    reader.dispose()
                }
            }
            frame.decodeToImageBitmap()
        }.getOrNull()
    }
