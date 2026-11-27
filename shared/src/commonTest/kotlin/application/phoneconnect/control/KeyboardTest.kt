package application.phoneconnect.control

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KeyboardTest {
    @Test
    fun typingBackspaceAutocorrectionAndUnicodeBecomeIncrementalEdits() {
        assertEquals(null, keyboardEdit("same", "same"))
        assertEquals(RemoteInput(InputKind.TextEdit, text = "i"), keyboardEdit("H", "Hi"))
        assertEquals(RemoteInput(InputKind.TextEdit, 1), keyboardEdit("Hi", "H"))
        assertEquals(RemoteInput(InputKind.TextEdit, 3, text = "he "), keyboardEdit("teh ", "the "))
        assertEquals(RemoteInput(InputKind.TextEdit, text = "\n"), keyboardEdit("Hi", "Hi\n"))
        assertEquals(RemoteInput(InputKind.TextEdit, 1), keyboardEdit("Hi 👩‍👩‍👧‍👦", "Hi "))
        assertEquals(RemoteInput(InputKind.TextEdit, 1, text = "é"), keyboardEdit("e", "é"))
    }

    @Test
    fun textEditsRejectUnboundedDeletesAndInvalidPayloads() {
        assertFailsWith<IllegalArgumentException> { RemoteInput(InputKind.TextEdit, -1) }
        assertFailsWith<IllegalArgumentException> { RemoteInput(InputKind.TextEdit, 4097) }
        assertFailsWith<IllegalArgumentException> {
            RemoteInput(
                InputKind.TextEdit,
                text = "x".repeat(4097),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            RemoteInput(
                InputKind.TextEdit,
                text = "\u0000",
            )
        }
        assertFailsWith<IllegalArgumentException> { RemoteInput(InputKind.TextEdit) }
    }
}
