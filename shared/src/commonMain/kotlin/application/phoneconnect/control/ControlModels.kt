package application.phoneconnect.control

import application.phoneconnect.gamepad.GamepadUdpStatus

enum class RemoteFeature { Control, Screen, Webcam, GameMode }

enum class RemotePhase { Requesting, AwaitingConsent, Active }

enum class InputKind { Move, Scroll, Click, DragStart, DragEnd, Key, Text, TextEdit }

enum class MouseButton { Left, Middle, Right }

enum class ControlKey { Enter, Backspace, Tab, Escape, Delete, Left, Right, Up, Down, Home, End, PageUp, PageDown, A, C, V, X, Z }

data class RemoteInput(
    val kind: InputKind,
    val x: Int = 0,
    val y: Int = 0,
    val text: String = "",
) {
    init {
        when (kind) {
            InputKind.Move -> {
                require(x in -2048..2048 && y in -2048..2048)
            }

            InputKind.Scroll -> {
                require(x in -20..20 && y in -20..20)
            }

            InputKind.Click -> {
                require(x in MouseButton.entries.indices)
            }

            InputKind.Key -> {
                require(x in ControlKey.entries.indices && y in 0..7)
            }

            InputKind.Text -> {
                require(text.isNotEmpty() && text.length <= 4096 && text.none { it == '\u0000' })
            }

            InputKind.TextEdit -> {
                require(
                    x in 0..4096 && y == 0 && text.length <= 4096 && (x > 0 || text.isNotEmpty()) &&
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
