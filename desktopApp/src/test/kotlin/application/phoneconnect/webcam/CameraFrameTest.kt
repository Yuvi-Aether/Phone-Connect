package application.phoneconnect.webcam

import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CameraFrameTest {
    private fun image(
        width: Int,
        height: Int,
        color: Color,
    ): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = color
        graphics.fillRect(0, 0, width, height)
        graphics.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    @Test
    fun convertsToBgrAndFitsPortraitWithoutStretching() {
        val pixels = cameraPixels(image(240, 480, Color.RED))
        assertEquals(640 * 480 * 3, pixels.size)
        val center = (240 * 640 + 320) * 3
        assertEquals(0, pixels[center].toInt() and 255)
        assertEquals(255, pixels[center + 2].toInt() and 255)
        assertEquals(0, pixels[(240 * 640 + 50) * 3 + 2].toInt() and 255)
    }

    @Test
    fun rejectsInvalidFramesBeforeDecodingLargeImages() {
        assertFailsWith<IllegalStateException> { cameraPixels(byteArrayOf(1, 2, 3)) }
        assertFailsWith<IllegalArgumentException> { cameraPixels(image(2000, 1, Color.BLACK)) }
        assertFailsWith<IllegalArgumentException> { cameraPixels(ByteArray(2 * 1024 * 1024 + 1)) }
    }
}
