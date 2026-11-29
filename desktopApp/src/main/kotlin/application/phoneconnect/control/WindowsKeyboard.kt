package application.phoneconnect.control

import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.Win32VK
import com.sun.jna.platform.win32.WinDef.DWORD
import com.sun.jna.platform.win32.WinDef.WORD
import com.sun.jna.platform.win32.WinUser.INPUT
import com.sun.jna.platform.win32.WinUser.KEYBDINPUT

private const val SHIFT_MODIFIER = 4

internal class WindowsKeyboard(
    private val send: (INPUT) -> Unit = ::sendWindowsInput,
) {
    private val heldKeys = mutableSetOf<Triple<Int, Int, Int>>()
    private val keys =
        arrayOf(
            Win32VK.VK_RETURN,
            Win32VK.VK_BACK,
            Win32VK.VK_TAB,
            Win32VK.VK_ESCAPE,
            Win32VK.VK_DELETE,
            Win32VK.VK_LEFT,
            Win32VK.VK_RIGHT,
            Win32VK.VK_UP,
            Win32VK.VK_DOWN,
            Win32VK.VK_HOME,
            Win32VK.VK_END,
            Win32VK.VK_PRIOR,
            Win32VK.VK_NEXT,
            Win32VK.VK_A,
            Win32VK.VK_C,
            Win32VK.VK_V,
            Win32VK.VK_X,
            Win32VK.VK_Z,
        )

    fun apply(input: RemoteInput) {
        if (input.kind == InputKind.Key) {
            pressShortcut(input)
        } else {
            if (input.kind == InputKind.TextEdit) repeat(input.x) { tap(Win32VK.VK_BACK.code) }
            input.text.forEach { character ->
                if (character == '\n') {
                    tap(Win32VK.VK_RETURN.code)
                } else {
                    key(0, character.code, KEYBDINPUT.KEYEVENTF_UNICODE)
                    key(0, character.code, KEYBDINPUT.KEYEVENTF_UNICODE or KEYBDINPUT.KEYEVENTF_KEYUP)
                }
            }
        }
    }

    private fun pressShortcut(input: RemoteInput) {
        val modifiers =
            listOf(Win32VK.VK_CONTROL to 1, Win32VK.VK_MENU to 2, Win32VK.VK_SHIFT to SHIFT_MODIFIER)
                .filter { input.y and it.second != 0 }
                .map { it.first.code }
        try {
            modifiers.forEach { key(it) }
            val code = keys[input.x].code
            val extended =
                if (code in Win32VK.VK_PRIOR.code..Win32VK.VK_DOWN.code || code == Win32VK.VK_DELETE.code) {
                    KEYBDINPUT.KEYEVENTF_EXTENDEDKEY
                } else {
                    0
                }
            tap(code, extended)
        } finally {
            modifiers.asReversed().forEach { runCatching { key(it, flags = KEYBDINPUT.KEYEVENTF_KEYUP) } }
        }
    }

    private fun tap(
        code: Int,
        flags: Int = 0,
    ) {
        key(code, flags = flags)
        key(code, flags = flags or KEYBDINPUT.KEYEVENTF_KEYUP)
    }

    private fun key(
        code: Int,
        scan: Int = 0,
        flags: Int = 0,
    ) {
        val packet = INPUT()
        packet.type = DWORD(INPUT.INPUT_KEYBOARD.toLong())
        packet.input.setType("ki")
        packet.input.ki.wVk = WORD(code.toLong())
        packet.input.ki.wScan = WORD(scan.toLong())
        packet.input.ki.dwFlags = DWORD(flags.toLong())
        send(packet)
        val held = Triple(code, scan, flags and KEYBDINPUT.KEYEVENTF_KEYUP.inv())
        if (flags and KEYBDINPUT.KEYEVENTF_KEYUP == 0) heldKeys.add(held) else heldKeys.remove(held)
    }

    fun release() {
        heldKeys.toList().forEach { (code, scan, flags) ->
            runCatching { key(code, scan, flags or KEYBDINPUT.KEYEVENTF_KEYUP) }
        }
    }
}

internal fun sendWindowsInput(packet: INPUT) {
    check(User32.INSTANCE.SendInput(DWORD(1), arrayOf(packet), packet.size()).toInt() == 1) {
        "Windows rejected input. Focus an ordinary application."
    }
}
