package application.phoneconnect.control

import kotlin.math.roundToInt

private const val MOTION_TAIL_NANOS = 24_000_000L

/** Smooths received motion with a 24 ms tail, without predicting beyond the received position. */
internal class Motion {
    private var x = 0L
    private var y = 0L
    private var last = 0L
    private var deadline = 0L
    val pending: Boolean get() = x != 0L || y != 0L

    fun add(
        dx: Int,
        dy: Int,
        now: Long,
    ) {
        if (!pending) last = now
        x += dx
        y += dy
        deadline = now + MOTION_TAIL_NANOS
    }

    fun step(now: Long): Pair<Int, Int> {
        val fraction =
            ((now - last).toDouble() / (deadline - last).coerceAtLeast(1)).coerceIn(0.0, 1.0)
        val dx = (x * fraction).roundToInt()
        val dy = (y * fraction).roundToInt()
        x -= dx
        y -= dy
        last = now
        return dx to dy
    }

    fun flush(): Pair<Int, Int> =
        (
            x
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                .toInt() to
                y
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    .toInt()
        ).also { clear() }

    fun clear() {
        x = 0
        y = 0
    }
}
