package application.phoneconnect.clipboard

import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

private interface ClipboardUser32 : StdCallLibrary {
    fun GetClipboardSequenceNumber(): Int
    fun GetClipboardOwner(): HWND?
}

internal class WindowsClipboardSource : ClipboardChangeSource {
    private val native by lazy {
        Native.load(
            "user32", ClipboardUser32::class.java, W32APIOptions.DEFAULT_OPTIONS
        )
    }
    private val processId by lazy { Kernel32.INSTANCE.GetCurrentProcessId() }

    override fun sequence(): Long = native.GetClipboardSequenceNumber().toLong() and 0xffffffffL

    internal fun isOwnedByPhoneConnect(): Boolean {
        val ownerPid = IntByReference()
        native.GetClipboardOwner()?.let { User32.INSTANCE.GetWindowThreadProcessId(it, ownerPid) }
        return ownerPid.value == processId
    }

    override fun snapshot(): ClipboardSnapshot {
        repeat(3) {
            val before = sequence()
            check(before != 0L) { "Clipboard unavailable" }
            val ownClipboard = isOwnedByPhoneConnect()
            val text = if (ownClipboard) null else {
                val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) clipboard.getData(
                    DataFlavor.stringFlavor
                ) as String
                else null
            }
            val after = sequence()
            if (before == after) return ClipboardSnapshot(after, text, ownClipboard)
            // Delayed rendering or a concurrent copy can change the counter while reading.
        }
        throw IllegalStateException("Clipboard changed while reading")
    }
}
