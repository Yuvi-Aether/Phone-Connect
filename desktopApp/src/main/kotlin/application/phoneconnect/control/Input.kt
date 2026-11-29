package application.phoneconnect.control

import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.LONG
import com.sun.jna.platform.win32.WinUser.INPUT
import kotlin.concurrent.thread

private const val MOUSE_MOVE = 0x0001
private const val LEFT_DOWN = 0x0002
private const val LEFT_UP = 0x0004
private const val RIGHT_DOWN = 0x0008
private const val RIGHT_UP = 0x0010
private const val MIDDLE_DOWN = 0x0020
private const val MIDDLE_UP = 0x0040
private const val MOUSE_WHEEL = 0x0800
private const val MOUSE_HORIZONTAL_WHEEL = 0x1000
private const val WHEEL_DELTA = 120
private const val UNSIGNED_INT_MASK = 0xffffffffL

internal class Input : PcInput {
    private val motion = Motion()
    private var motionThread: Thread? = null
    private var motionFailure: Exception? = null
    private var dragging = false
    private val heldMouseButtons = mutableSetOf<Int>()
    private val keyboard = WindowsKeyboard()

    @Synchronized
    override fun apply(input: RemoteInput) {
        motionFailure?.let {
            motionFailure = null
            throw it
        }
        if (input.kind != InputKind.Move) flushMotion()
        when (input.kind) {
            InputKind.Move -> {
                motion.add(input.x, input.y, System.nanoTime())
                startMotion()
            }

            InputKind.Scroll -> {
                if (input.y != 0) mouse(MOUSE_WHEEL, data = input.y * WHEEL_DELTA)
                if (input.x != 0) mouse(MOUSE_HORIZONTAL_WHEEL, data = input.x * WHEEL_DELTA)
            }

            InputKind.Click -> {
                val down = intArrayOf(LEFT_DOWN, MIDDLE_DOWN, RIGHT_DOWN)[input.x]
                mouse(down)
                mouse(down shl 1)
            }

            InputKind.DragStart -> {
                if (!dragging) {
                    mouse(LEFT_DOWN)
                    dragging = true
                }
            }

            InputKind.DragEnd -> {
                release()
            }

            InputKind.Text, InputKind.TextEdit, InputKind.Key -> {
                keyboard.apply(input)
            }
        }
    }

    private fun startMotion() {
        if (motionThread != null || !motion.pending) return
        val worker =
            thread(start = false, isDaemon = true, name = "Phone Connect pointer") {
                runCatching { runMotion() }.onFailure { error ->
                    if (error !is Exception) throw error
                    synchronized(this@Input) {
                        if (motionThread === Thread.currentThread()) {
                            release()
                            motionFailure = error
                        }
                    }
                }
            }
        motionThread = worker
        worker.start()
    }

    private fun runMotion() {
        MotionTimer().use { timer ->
            do {
                timer.tick()
            } while (stepMotion())
        }
    }

    private fun stepMotion(): Boolean =
        synchronized(this) {
            if (motionThread !== Thread.currentThread()) return false
            val (x, y) = motion.step(System.nanoTime())
            if (x != 0 || y != 0) mouse(MOUSE_MOVE, x, y)
            if (!motion.pending) motionThread = null
            motion.pending
        }

    private fun flushMotion() {
        motionThread = null
        val (x, y) = motion.flush()
        if (x != 0 || y != 0) mouse(MOUSE_MOVE, x, y)
    }

    private fun mouse(
        flags: Int,
        x: Int = 0,
        y: Int = 0,
        data: Int = 0,
    ) {
        val packet = INPUT()
        packet.type = DWORD(0)
        packet.input.setType("mi")
        packet.input.mi.dx = LONG(x.toLong())
        packet.input.mi.dy = LONG(y.toLong())
        packet.input.mi.mouseData = DWORD(data.toLong() and UNSIGNED_INT_MASK)
        packet.input.mi.dwFlags = DWORD(flags.toLong())
        sendWindowsInput(packet)
        if (flags in listOf(LEFT_DOWN, RIGHT_DOWN, MIDDLE_DOWN)) heldMouseButtons.add(flags shl 1)
        if (flags in listOf(LEFT_UP, RIGHT_UP, MIDDLE_UP)) heldMouseButtons.remove(flags)
    }

    @Synchronized
    override fun release() {
        motionThread = null
        motion.clear()
        motionFailure = null
        keyboard.release()
        dragging = false
        heldMouseButtons.toList().forEach { runCatching { mouse(it) } }
    }
}
