package application.phoneconnect.control

internal class ScreenFramePacer {
    private var nextFrameNanos = 0L
    private var averageWorkNanos = 0L

    fun shouldCapture(nowNanos: Long): Boolean = nowNanos + 1_000_000L >= nextFrameNanos

    fun encoded(
        startNanos: Long,
        finishNanos: Long,
    ) {
        require(finishNanos >= startNanos)
        val work = finishNanos - startNanos
        averageWorkNanos = if (averageWorkNanos == 0L) work else (averageWorkNanos * 3 + work) / 4
        // Leave processing headroom while allowing fast devices to reach the 60 fps ceiling.
        val interval = maxOf(16_666_667L, averageWorkNanos + averageWorkNanos / 4)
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
