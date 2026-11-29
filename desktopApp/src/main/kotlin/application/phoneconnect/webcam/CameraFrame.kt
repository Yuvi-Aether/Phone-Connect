package application.phoneconnect.webcam

import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.awt.image.DataBufferByte
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

private const val MAX_CAMERA_FRAME_BYTES = 2 * 1024 * 1024
private const val MAX_CAMERA_DIMENSION = 1920
private const val MAX_CAMERA_PIXELS = 1920 * 1080

internal fun cameraImage(bytes: ByteArray): BufferedImage {
    require(bytes.size in 1..MAX_CAMERA_FRAME_BYTES) { "Invalid camera frame size" }
    ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
        val decoder =
            ImageIO.getImageReaders(input).asSequence().firstOrNull()
                ?: error("Unsupported camera frame")
        try {
            decoder.input = input
            val width = decoder.getWidth(0)
            val height = decoder.getHeight(0)
            require(
                width in 1..MAX_CAMERA_DIMENSION && height in 1..MAX_CAMERA_DIMENSION &&
                    width.toLong() * height <= MAX_CAMERA_PIXELS,
            ) { "Camera frame dimensions exceed the limit" }
            return decoder.read(0)
        } finally {
            decoder.dispose()
        }
    }
}

internal fun cameraPixels(bytes: ByteArray): ByteArray {
    val source = cameraImage(bytes)
    val output =
        BufferedImage(VirtualCamera.WIDTH, VirtualCamera.HEIGHT, BufferedImage.TYPE_3BYTE_BGR)
    val graphics = output.createGraphics()
    try {
        graphics.color = Color.BLACK
        graphics.fillRect(0, 0, output.width, output.height)
        graphics.setRenderingHint(
            RenderingHints.KEY_INTERPOLATION,
            RenderingHints.VALUE_INTERPOLATION_BILINEAR,
        )
        val scale =
            minOf(output.width.toDouble() / source.width, output.height.toDouble() / source.height)
        val width = (source.width * scale).toInt().coerceAtLeast(1)
        val height = (source.height * scale).toInt().coerceAtLeast(1)
        graphics.drawImage(
            source,
            (output.width - width) / 2,
            (output.height - height) / 2,
            width,
            height,
            null,
        )
    } finally {
        graphics.dispose()
        source.flush()
    }
    return (output.raster.dataBuffer as DataBufferByte).data
}
