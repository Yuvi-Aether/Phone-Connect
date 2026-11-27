package application.phoneconnect.control

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.LONG
import com.sun.jna.platform.win32.WinDef.WORD
import com.sun.jna.platform.win32.WinUser.INPUT
import kotlin.concurrent.thread

internal class Input : PcInput {
    private val motion = Motion()
    private var motionThread: Thread? = null
    private var motionFailure: Exception? = null
    private var dragging = false
    private val heldMouseButtons = mutableSetOf<Int>()
    private val heldKeys = mutableSetOf<Triple<Int, Int, Int>>()
    private val keys = intArrayOf(
        0x0D,
        0x08,
        0x09,
        0x1B,
        0x2E,
        0x25,
        0x27,
        0x26,
        0x28,
        0x24,
        0x23,
        0x21,
        0x22,
        0x41,
        0x43,
        0x56,
        0x58,
        0x5A
    )

    @Synchronized
    override fun apply(input: RemoteInput) {
        motionFailure?.let { motionFailure = null; throw it }
        if (input.kind != InputKind.Move) flushMotion()
        when (input.kind) {
            InputKind.Move -> {
                motion.add(input.x, input.y, System.nanoTime())
                startMotion()
            }

            InputKind.Scroll -> {
                if (input.y != 0) mouse(0x0800, data = input.y * 120)
                if (input.x != 0) mouse(0x1000, data = input.x * 120)
            }

            InputKind.Click -> {
                val down = intArrayOf(0x0002, 0x0020, 0x0008)[input.x]
                mouse(down)
                mouse(down shl 1)
            }

            InputKind.DragStart -> if (!dragging) {
                mouse(0x0002)
                dragging = true
            }

            InputKind.DragEnd -> release()
            InputKind.Text, InputKind.TextEdit -> {
                if (input.kind == InputKind.TextEdit) repeat(input.x) {
                    key(0x08)
                    key(0x08, flags = 0x0002)
                }
                input.text.forEach {
                    if (it == '\n') {
                        key(0x0D)
                        key(0x0D, flags = 0x0002)
                    } else {
                        key(0, it.code, 0x0004)
                        key(0, it.code, 0x0004 or 0x0002)
                    }
                }
            }

            InputKind.Key -> {
                val modifiers =
                    listOf(0x11 to 1, 0x12 to 2, 0x10 to 4).filter { input.y and it.second != 0 }
                        .map { it.first }
                try {
                    modifiers.forEach { key(it) }
                    val code = keys[input.x]
                    val extended = if (code in 0x21..0x28 || code == 0x2E) 0x0001 else 0
                    key(code, flags = extended)
                    key(code, flags = extended or 0x0002)
                } finally {
                    modifiers.asReversed().forEach { runCatching { key(it, flags = 0x0002) } }
                }
            }
        }
    }

    private fun startMotion() {
        if (motionThread != null || !motion.pending) return
        val worker = thread(start = false, isDaemon = true, name = "Phone Connect pointer") {
            try {
                MotionTimer().use { timer ->
                    while (true) {
                        timer.tick()
                        synchronized(this@Input) {
                            if (motionThread !== Thread.currentThread()) return@thread
                            val (x, y) = motion.step(System.nanoTime())
                            if (x != 0 || y != 0) mouse(0x0001, x, y)
                            if (!motion.pending) {
                                motionThread = null
                                return@thread
                            }
                        }
                    }
                }
            } catch (error: Exception) {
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

    private fun flushMotion() {
        motionThread = null
        val (x, y) = motion.flush()
        if (x != 0 || y != 0) mouse(0x0001, x, y)
    }

    private fun mouse(flags: Int, x: Int = 0, y: Int = 0, data: Int = 0) {
        val packet = INPUT()
        packet.type = DWORD(0)
        packet.input.setType("mi")
        packet.input.mi.dx = LONG(x.toLong())
        packet.input.mi.dy = LONG(y.toLong())
        packet.input.mi.mouseData = DWORD(data.toLong() and 0xffffffffL)
        packet.input.mi.dwFlags = DWORD(flags.toLong())
        send(packet)
        if (flags in listOf(0x0002, 0x0008, 0x0020)) heldMouseButtons.add(flags shl 1)
        if (flags in listOf(0x0004, 0x0010, 0x0040)) heldMouseButtons.remove(flags)
    }

    private fun key(code: Int, scan: Int = 0, flags: Int = 0) {
        val packet = INPUT()
        packet.type = DWORD(1)
        packet.input.setType("ki")
        packet.input.ki.wVk = WORD(code.toLong())
        packet.input.ki.wScan = WORD(scan.toLong())
        packet.input.ki.dwFlags = DWORD(flags.toLong())
        send(packet)
        val held = Triple(code, scan, flags and 0x0002.inv())
        if (flags and 0x0002 == 0) heldKeys.add(held) else heldKeys.remove(held)
    }

    private fun send(packet: INPUT) {
        check(User32.INSTANCE.SendInput(DWORD(1), arrayOf(packet), packet.size()).toInt() == 1) {
            "Windows rejected input. Focus an ordinary application."
        }
    }

    @Synchronized
    override fun release() {
        motionThread = null
        motion.clear()
        motionFailure = null
        heldKeys.toList()
            .forEach { (code, scan, flags) -> runCatching { key(code, scan, flags or 0x0002) } }
        dragging = false
        heldMouseButtons.toList().forEach { runCatching { mouse(it) } }
    }
}
