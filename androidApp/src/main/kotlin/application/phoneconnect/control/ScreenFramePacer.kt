package application.phoneconnect.control

private const val CAPTURE_TOLERANCE_NANOS = 1_000_000L
private const val MIN_FRAME_INTERVAL_NANOS = 16_666_667L
private const val WORK_HISTORY_WEIGHT = 3
private const val WORK_AVERAGE_SAMPLES = 4
private const val HEADROOM_DIVISOR = 4

internal class ScreenFramePacer {
    private var nextFrameNanos = 0L
    private var averageWorkNanos = 0L

    fun shouldCapture(nowNanos: Long): Boolean = nowNanos + CAPTURE_TOLERANCE_NANOS >= nextFrameNanos

    fun encoded(
        startNanos: Long,
        finishNanos: Long,
    ) {
        require(finishNanos >= startNanos)
        val work = finishNanos - startNanos
        averageWorkNanos =
            if (averageWorkNanos == 0L) {
                work
            } else {
                (averageWorkNanos * WORK_HISTORY_WEIGHT + work) / WORK_AVERAGE_SAMPLES
            }
        // Leave processing headroom while allowing fast devices to reach the 60 fps ceiling.
        val interval = maxOf(MIN_FRAME_INTERVAL_NANOS, averageWorkNanos + averageWorkNanos / HEADROOM_DIVISOR)
        nextFrameNanos =
            if (nextFrameNanos == 0L ||
                startNanos - nextFrameNanos >= interval
            ) {
                startNanos + interval
            } else {
                nextFrameNanos + interval
            }
    }
}
