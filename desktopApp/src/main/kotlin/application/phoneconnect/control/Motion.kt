package application.phoneconnect.control

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.ptr.LongByReference
import com.sun.jna.win32.StdCallLibrary
import kotlin.math.roundToInt

/** Smooths received motion with a 24 ms tail, without predicting beyond the received position. */
internal class Motion {
    private var x = 0L
    private var y = 0L
    private var last = 0L
    private var deadline = 0L
    val pending: Boolean get() = x != 0L || y != 0L

    fun add(dx: Int, dy: Int, now: Long) {
        if (!pending) last = now
        x += dx
        y += dy
        deadline = now + 24_000_000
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

    fun flush(): Pair<Int, Int> = (x.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        .toInt() to y.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
        .toInt()).also { clear() }

    fun clear() {
        x = 0; y = 0
    }
}

internal class MotionTimer : AutoCloseable {
    private val api = Native.load("kernel32", TimerApi::class.java)
    private val handle = checkNotNull(
        api.CreateWaitableTimerExW(null, null, 2, 0x00100002) ?: api.CreateWaitableTimerExW(
            null,
            null,
            0,
            0x00100002
        )
    ) { "Windows could not create the pointer timer" }

    init {
        if (!api.SetWaitableTimer(handle, LongByReference(-80_000), 8, null, null, false)) {
            close()
            error("Windows could not start the pointer timer")
        }
    }

    fun tick() {
        check(Kernel32.INSTANCE.WaitForSingleObject(handle, 1000) == 0) { "Pointer timer failed" }
    }

    override fun close() {
        Kernel32.INSTANCE.CloseHandle(handle)
    }

    private interface TimerApi : StdCallLibrary {
        fun CreateWaitableTimerExW(
            attributes: Pointer?, name: WString?, flags: Int, access: Int
        ): HANDLE?

        fun SetWaitableTimer(
            handle: HANDLE,
            due: LongByReference,
            period: Int,
            callback: Pointer?,
            argument: Pointer?,
            resume: Boolean
        ): Boolean
    }
}
