package application.phoneconnect.webcam

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.util.Size
import android.view.Surface
import kotlin.math.abs

private const val MAX_CAPTURE_PIXELS = 1280 * 720
private const val PREFERRED_CAPTURE_PIXELS = 640 * 480
private const val FAST_FRAME_INTERVAL_NANOS = 16_666_667L
private const val FAST_FRAME_RATE = 60
private const val DEFAULT_FRAME_RATE = 30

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
        ).filter { it.width % 2 == 0 && it.height % 2 == 0 && it.width * it.height <= MAX_CAPTURE_PIXELS }
        .minByOrNull { abs(it.width * it.height - PREFERRED_CAPTURE_PIXELS) } ?: error("No supported camera size")

internal fun automaticFrameRate(
    info: CameraCharacteristics,
    size: Size,
): Int {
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
): Int =
    if (minFrameDurationNanos in 0..FAST_FRAME_INTERVAL_NANOS &&
        ranges.any { it.first <= FAST_FRAME_RATE && it.last == FAST_FRAME_RATE }
    ) {
        FAST_FRAME_RATE
    } else {
        DEFAULT_FRAME_RATE
    }

internal fun recordingRequest(
    device: CameraDevice,
    surface: Surface,
    info: CameraCharacteristics,
    fps: Int,
): CaptureRequest =
    device
        .createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        .apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            val modes = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            if (CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO in modes) {
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            info
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
                ?.filter { it.lower <= fps && it.upper >= fps }
                ?.minWithOrNull(compareBy({ it.upper }, { it.lower }))
                ?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        }.build()
