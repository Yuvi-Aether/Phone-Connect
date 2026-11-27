package application.phoneconnect.webcam

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.util.Size
import java.nio.ByteBuffer
import kotlin.math.abs

internal fun cameraInfo(
    context: Context,
    front: Boolean,
): Pair<String, CameraCharacteristics> {
    val manager = context.getSystemService(CameraManager::class.java)
    val facing =
        if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
    val id =
        manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == facing
        } ?: error("Selected camera unavailable")
    return id to manager.getCameraCharacteristics(id)
}

internal fun cameraSize(info: CameraCharacteristics): Size =
    checkNotNull(info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP))
        .getOutputSizes(
            ImageFormat.YUV_420_888,
        ).filter { it.width % 2 == 0 && it.height % 2 == 0 && it.width * it.height <= 1280 * 720 }
        .minByOrNull { abs(it.width * it.height - 640 * 480) } ?: error("No supported camera size")

internal fun automaticFrameRate(info: CameraCharacteristics): Int {
    val size = cameraSize(info)
    val duration =
        checkNotNull(info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)).getOutputMinFrameDuration(
            ImageFormat.YUV_420_888,
            size,
        )
    val ranges =
        info
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { it.lower..it.upper }
            .orEmpty()
    return automaticFrameRate(ranges, duration)
}

internal fun automaticFrameRate(
    ranges: List<IntRange>,
    minFrameDurationNanos: Long,
): Int = if (minFrameDurationNanos in 0..16_666_667L && ranges.any { it.first <= 60 && it.last == 60 }) 60 else 30

internal fun packNv21(
    width: Int,
    height: Int,
    planes: List<ByteBuffer>,
    rows: IntArray,
    pixels: IntArray,
): ByteArray {
    require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 && width.toLong() * height <= 1920 * 1080)
    require(planes.size == 3 && rows.size == 3 && pixels.size == 3)
    val result = ByteArray(width * height * 3 / 2)
    planes.forEachIndexed { plane, buffer ->
        require(rows[plane] > 0 && pixels[plane] > 0)
        val w = if (plane == 0) width else width / 2
        val h = if (plane == 0) height else height / 2
        val rowBytes = (w - 1) * pixels[plane] + 1
        require(
            rows[plane] >= rowBytes && buffer.remaining() >= (h - 1) * rows[plane] + rowBytes,
        ) { "Truncated camera plane" }
        repeat(h) { y ->
            if (plane == 0 && pixels[plane] == 1) {
                buffer.duplicate().apply {
                    position(buffer.position() + y * rows[plane])
                    get(
                        result,
                        y * width,
                        width,
                    )
                }
                return@repeat
            }
            repeat(w) { x ->
                val source = buffer.position() + y * rows[plane] + x * pixels[plane]
                val target =
                    if (plane == 0) {
                        y * width + x
                    } else {
                        width * height + y * width + x * 2 + if (plane == 2) 0 else 1
                    }
                result[target] = buffer.get(source)
            }
        }
    }
    return result
}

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
                90,
                180,
                270,
            ) && width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0,
    )
    require(data.size == width * height * 3 / 2)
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
                val target =
                    offset +
                        when (degrees) {
                            90 -> (x * h + h - 1 - y) * step
                            180 -> ((h - 1 - y) * w + w - 1 - x) * step
                            else -> ((w - 1 - x) * h + y) * step
                        }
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
    require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0 && data.size == width * height * 3 / 2)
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
