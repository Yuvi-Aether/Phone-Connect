package application.phoneconnect.control

import application.phoneconnect.windowsFunctionMapper
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.ptr.LongByReference
import com.sun.jna.win32.StdCallLibrary

private const val HIGH_RESOLUTION_TIMER = 2
private const val TIMER_ACCESS = 0x00100002
private const val TICK_DELAY_100_NANOS = -80_000L
private const val TICK_PERIOD_MILLIS = 8
private const val TICK_TIMEOUT_MILLIS = 1000

internal class MotionTimer : AutoCloseable {
    private val api =
        Native.load(
            "kernel32",
            TimerApi::class.java,
            mapOf(Library.OPTION_FUNCTION_MAPPER to windowsFunctionMapper),
        )
    private val handle =
        checkNotNull(
            api.createWaitableTimerExW(null, null, HIGH_RESOLUTION_TIMER, TIMER_ACCESS) ?: api.createWaitableTimerExW(
                null,
                null,
                0,
                TIMER_ACCESS,
            ),
        ) { "Windows could not create the pointer timer" }

    init {
        if (!api.setWaitableTimer(
                handle,
                LongByReference(TICK_DELAY_100_NANOS),
                TICK_PERIOD_MILLIS,
                null,
                null,
                false,
            )
        ) {
            close()
            error("Windows could not start the pointer timer")
        }
    }

    fun tick() {
        check(Kernel32.INSTANCE.WaitForSingleObject(handle, TICK_TIMEOUT_MILLIS) == WinBase.WAIT_OBJECT_0) {
            "Pointer timer failed"
        }
    }

    override fun close() {
        Kernel32.INSTANCE.CloseHandle(handle)
    }

    private interface TimerApi : StdCallLibrary {
        fun createWaitableTimerExW(
            attributes: Pointer?,
            name: WString?,
            flags: Int,
            access: Int,
        ): HANDLE?

        fun setWaitableTimer(
            handle: HANDLE,
            due: LongByReference,
            period: Int,
            callback: Pointer?,
            argument: Pointer?,
            resume: Boolean,
        ): Boolean
    }
}
