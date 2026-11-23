package application.phoneconnect.control

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

@Composable
internal fun screenFrame(frame: ByteArray?): ImageBitmap? {
    val bitmap by produceState<ImageBitmap?>(null, frame) {
        if (frame == null) return@produceState
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                MemoryCacheImageInputStream(ByteArrayInputStream(frame)).use { source ->
                    val readers = ImageIO.getImageReaders(source)
                    check(readers.hasNext())
                    val reader = readers.next()
                    try {
                        reader.input = source
                        check(reader.getWidth(0) in 1..1920 && reader.getHeight(0) in 1..1920)
                    } finally { reader.dispose() }
                }
                frame.decodeToImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) value = decoded
    }
    return bitmap
}
