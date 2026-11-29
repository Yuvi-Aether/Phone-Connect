package application.phoneconnect.control

import com.sun.jna.platform.win32.WinUser.INPUT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WindowsKeyboardTest {
    @Test
    fun shortcutsKeepTheirWindowsKeyCodesAndExtendedFlags() {
        val packets = mutableListOf<KeyPacket>()
        val keyboard = WindowsKeyboard { packets.add(it.keyPacket()) }
        val codes =
            listOf(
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
                0x5A,
            )
        for ((index, code) in codes.withIndex()) {
            packets.clear()
            keyboard.apply(RemoteInput(InputKind.Key, index))
            val flags = if (code in 0x21..0x28 || code == 0x2E) 1 else 0
            assertEquals(listOf(KeyPacket(code, 0, flags), KeyPacket(code, 0, flags or 2)), packets)
        }
        packets.clear()
        keyboard.release()
        assertEquals(emptyList(), packets)
    }

    @Test
    fun textEditsKeepBackspacesNewlinesAndUtf16Characters() {
        val packets = mutableListOf<KeyPacket>()
        val keyboard = WindowsKeyboard { packets.add(it.keyPacket()) }
        keyboard.apply(RemoteInput(InputKind.TextEdit, 2, text = "ü\n👋"))
        assertEquals(
            listOf(
                KeyPacket(0x08, 0, 0),
                KeyPacket(0x08, 0, 2),
                KeyPacket(0x08, 0, 0),
                KeyPacket(0x08, 0, 2),
                KeyPacket(0, 0xFC, 4),
                KeyPacket(0, 0xFC, 6),
                KeyPacket(0x0D, 0, 0),
                KeyPacket(0x0D, 0, 2),
                KeyPacket(0, 0xD83D, 4),
                KeyPacket(0, 0xD83D, 6),
                KeyPacket(0, 0xDC4B, 4),
                KeyPacket(0, 0xDC4B, 6),
            ),
            packets,
        )
    }

    @Test
    fun failedKeyReleaseStillReleasesModifiersAndCanBeRetried() {
        val packets = mutableListOf<KeyPacket>()
        var rejectRelease = true
        val keyboard =
            WindowsKeyboard { packet ->
                val key = packet.keyPacket()
                check(!(rejectRelease && key == KeyPacket(0x43, 0, 2))) { "Input rejected" }
                packets.add(key)
            }
        assertFailsWith<IllegalStateException> {
            keyboard.apply(RemoteInput(InputKind.Key, ControlKey.C.ordinal, 7))
        }
        assertEquals(
            listOf(
                KeyPacket(0x11, 0, 0),
                KeyPacket(0x12, 0, 0),
                KeyPacket(0x10, 0, 0),
                KeyPacket(0x43, 0, 0),
                KeyPacket(0x10, 0, 2),
                KeyPacket(0x12, 0, 2),
                KeyPacket(0x11, 0, 2),
            ),
            packets,
        )
        packets.clear()
        rejectRelease = false
        keyboard.release()
        keyboard.release()
        assertEquals(listOf(KeyPacket(0x43, 0, 2)), packets)
    }

    private data class KeyPacket(
        val code: Int,
        val scan: Int,
        val flags: Int,
    )

    private fun INPUT.keyPacket(): KeyPacket {
        assertEquals(INPUT.INPUT_KEYBOARD, type.toInt())
        return KeyPacket(input.ki.wVk.toInt(), input.ki.wScan.toInt(), input.ki.dwFlags.toInt())
    }
}
