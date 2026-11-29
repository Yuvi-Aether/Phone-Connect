package application.phoneconnect.control

import application.phoneconnect.gamepad.GamepadUdpStatus

enum class RemoteFeature { Control, Screen, Webcam, GameMode }

enum class RemotePhase { Requesting, AwaitingConsent, Active }

enum class InputKind { Move, Scroll, Click, DragStart, DragEnd, Key, Text, TextEdit }

enum class MouseButton { Left, Middle, Right }

enum class ControlKey {
    Enter,
    Backspace,
    Tab,
    Escape,
    Delete,
    Left,
    Right,
    Up,
    Down,
    Home,
    End,
    PageUp,
    PageDown,
    A,
    C,
    V,
    X,
    Z,
}

data class RemoteInput(
    val kind: InputKind,
    val x: Int = 0,
    val y: Int = 0,
    val text: String = "",
) {
    init {
        when (kind) {
            InputKind.Move -> {
                require(x in -MAX_POINTER_DELTA..MAX_POINTER_DELTA && y in -MAX_POINTER_DELTA..MAX_POINTER_DELTA)
            }

            InputKind.Scroll -> {
                require(x in -MAX_SCROLL_DELTA..MAX_SCROLL_DELTA && y in -MAX_SCROLL_DELTA..MAX_SCROLL_DELTA)
            }

            InputKind.Click -> {
                require(x in MouseButton.entries.indices)
            }

            InputKind.Key -> {
                require(x in ControlKey.entries.indices && y in 0..ALL_KEY_MODIFIERS)
            }

            InputKind.Text -> {
                require(text.isNotEmpty() && text.length <= MAX_REMOTE_TEXT_LENGTH && text.none { it == '\u0000' })
            }

            InputKind.TextEdit -> {
                require(
                    x in 0..MAX_REMOTE_TEXT_LENGTH && y == 0 && text.length <= MAX_REMOTE_TEXT_LENGTH &&
                        (x > 0 || text.isNotEmpty()) &&
                        text.none { it == '\u0000' },
                )
            }

            else -> {
                require(x == 0 && y == 0)
            }
        }
    }
}

/** Replaces the changed tail while the remote caret remains at the end of keyboard input. */
internal fun keyboardEdit(
    previous: String,
    next: String,
): RemoteInput? {
    if (previous == next) return null
    val characters = Regex("\\X")
    val old = characters.findAll(previous).map { it.value }.toList()
    val new = characters.findAll(next).map { it.value }.toList()
    var prefix = 0
    while (prefix < minOf(old.size, new.size) && old[prefix] == new[prefix]) prefix++
    return RemoteInput(
        InputKind.TextEdit,
        old.size - prefix,
        text = new.drop(prefix).joinToString(""),
    )
}

data class RemoteSessionState(
    val peerId: String,
    val feature: RemoteFeature,
    val id: String,
    val phase: RemotePhase,
    val gamepadUdp: GamepadUdpStatus? = null,
)

/** Implemented by the Windows app. No operating-system input API enters shared code. */
interface PcInput {
    fun apply(input: RemoteInput)

    fun release()
}

internal const val MAX_POINTER_DELTA = 2048
internal const val MAX_SCROLL_DELTA = 20
internal const val ALL_KEY_MODIFIERS = 7
internal const val MAX_REMOTE_TEXT_LENGTH = 4096
internal const val CONTROL_MODIFIER = 1
internal const val ALT_MODIFIER = 2
internal const val SHIFT_MODIFIER = 4
