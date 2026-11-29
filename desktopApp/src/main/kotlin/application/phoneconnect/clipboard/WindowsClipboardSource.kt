package application.phoneconnect.clipboard

import application.phoneconnect.windowsFunctionMapper
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

private const val UNSIGNED_INT_MASK = 0xffffffffL
private const val SNAPSHOT_ATTEMPTS = 3

private interface ClipboardUser32 : StdCallLibrary {
    fun getClipboardSequenceNumber(): Int

    fun getClipboardOwner(): HWND?
}

internal class WindowsClipboardSource : ClipboardChangeSource {
    private val native by lazy {
        Native.load(
            "user32",
            ClipboardUser32::class.java,
            W32APIOptions.DEFAULT_OPTIONS + (Library.OPTION_FUNCTION_MAPPER to windowsFunctionMapper),
        )
    }
    private val processId by lazy { Kernel32.INSTANCE.GetCurrentProcessId() }

    override fun sequence(): Long = native.getClipboardSequenceNumber().toLong() and UNSIGNED_INT_MASK

    internal fun isOwnedByPhoneConnect(): Boolean {
        val ownerPid = IntByReference()
        native.getClipboardOwner()?.let { User32.INSTANCE.GetWindowThreadProcessId(it, ownerPid) }
        return ownerPid.value == processId
    }

    override fun snapshot(): ClipboardSnapshot {
        repeat(SNAPSHOT_ATTEMPTS) {
            val before = sequence()
            check(before != 0L) { "Clipboard unavailable" }
            val ownClipboard = isOwnedByPhoneConnect()
            val text =
                if (ownClipboard) {
                    null
                } else {
                    val clipboard = Toolkit.getDefaultToolkit().systemClipboard
                    if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                        clipboard.getData(
                            DataFlavor.stringFlavor,
                        ) as String
                    } else {
                        null
                    }
                }
            val after = sequence()
            if (before == after) return ClipboardSnapshot(after, text, ownClipboard)
            // Delayed rendering or a concurrent copy can change the counter while reading.
        }
        error("Clipboard changed while reading")
    }
}
