package application.phoneconnect.webcam

import java.nio.ByteBuffer

private const val MAX_CAMERA_PIXELS = 1920 * 1080
private const val YUV_PLANE_COUNT = 3
private const val NV21_BYTES_PER_TWO_PIXELS = 3
internal const val QUARTER_TURN_DEGREES = 90
internal const val HALF_TURN_DEGREES = 180
internal const val THREE_QUARTER_TURN_DEGREES = 270
internal const val FULL_TURN_DEGREES = 360

internal fun packNv21(
    width: Int,
    height: Int,
    planes: List<ByteBuffer>,
    rows: IntArray,
    pixels: IntArray,
): ByteArray {
    require(
        width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 && width.toLong() * height <= MAX_CAMERA_PIXELS,
    )
    require(planes.size == YUV_PLANE_COUNT && rows.size == YUV_PLANE_COUNT && pixels.size == YUV_PLANE_COUNT)
    val result = ByteArray(width * height * NV21_BYTES_PER_TWO_PIXELS / 2)
    planes.forEachIndexed { plane, buffer ->
        copyNv21Plane(result, width, height, plane, buffer, rows[plane], pixels[plane])
    }
    return result
}

private fun copyNv21Plane(
    result: ByteArray,
    width: Int,
    height: Int,
    plane: Int,
    buffer: ByteBuffer,
    rowStride: Int,
    pixelStride: Int,
) {
    require(rowStride > 0 && pixelStride > 0)
    val planeWidth = if (plane == 0) width else width / 2
    val planeHeight = if (plane == 0) height else height / 2
    val rowBytes = (planeWidth - 1) * pixelStride + 1
    require(rowStride >= rowBytes && buffer.remaining() >= (planeHeight - 1) * rowStride + rowBytes) {
        "Truncated camera plane"
    }
    if (plane == 0 && pixelStride == 1) {
        repeat(planeHeight) { y ->
            buffer.duplicate().apply {
                position(buffer.position() + y * rowStride)
                get(result, y * width, width)
            }
        }
    } else {
        repeat(planeHeight) { y ->
            repeat(planeWidth) { x ->
                val source = buffer.position() + y * rowStride + x * pixelStride
                result[nv21PlaneOffset(plane, x, y, width, height)] = buffer.get(source)
            }
        }
    }
}

private fun nv21PlaneOffset(
    plane: Int,
    x: Int,
    y: Int,
    width: Int,
    height: Int,
): Int = if (plane == 0) y * width + x else width * height + y * width + x * 2 + if (plane == 2) 0 else 1

internal fun rotateNv21(
    data: ByteArray,
    width: Int,
    height: Int,
    degrees: Int,
): ByteArray {
    require(
        degrees in
            listOf(
                0,
                QUARTER_TURN_DEGREES,
                HALF_TURN_DEGREES,
                THREE_QUARTER_TURN_DEGREES,
            ) && width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0,
    )
    require(data.size == width * height * NV21_BYTES_PER_TWO_PIXELS / 2)
    if (degrees == 0) return data
    val result = ByteArray(data.size)
    repeat(2) { plane ->
        val step = if (plane == 0) 1 else 2
        val w = width / step
        val h = height / step
        val offset = if (plane == 0) 0 else width * height
        repeat(h) { y ->
            repeat(w) { x ->
                val source = offset + (y * w + x) * step
                val target = offset + rotatedPixelOffset(x, y, w, h, degrees, step)
                result[target] = data[source]
                if (step == 2) result[target + 1] = data[source + 1]
            }
        }
    }
    return result
}

internal fun mirrorNv21(
    data: ByteArray,
    width: Int,
    height: Int,
) {
    require(
        width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 &&
            data.size == width * height * NV21_BYTES_PER_TWO_PIXELS / 2,
    )
    repeat(2) { plane ->
        val step = if (plane == 0) 1 else 2
        val offset = if (plane == 0) 0 else width * height
        repeat(height / step) { y ->
            repeat(width / step / 2) { x ->
                val left = offset + y * width + x * step
                val right = offset + y * width + width - (x + 1) * step
                repeat(step) { channel ->
                    val value = data[left + channel]
                    data[left + channel] = data[right + channel]
                    data[right + channel] = value
                }
            }
        }
    }
}

private fun rotatedPixelOffset(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    degrees: Int,
    step: Int,
): Int =
    when (degrees) {
        QUARTER_TURN_DEGREES -> (x * height + height - 1 - y) * step
        HALF_TURN_DEGREES -> ((height - 1 - y) * width + width - 1 - x) * step
        else -> ((width - 1 - x) * height + y) * step
    }
