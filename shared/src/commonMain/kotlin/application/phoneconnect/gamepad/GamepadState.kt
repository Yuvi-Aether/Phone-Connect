package application.phoneconnect.gamepad

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

private const val DPAD_DEAD_ZONE = 0.32f

enum class GamepadControl(
    val label: String,
    private val usesButtonBit: Boolean = true,
) {
    // The first ten entries are in HID button order.
    A("A"),
    B("B"),
    X("X"),
    Y("Y"),
    LeftBumper("LB"),
    RightBumper("RB"),
    View("View"),
    Menu("Menu"),
    LeftClick("L3"),
    RightClick("R3"),
    LeftStick("Left stick", usesButtonBit = false),
    RightStick("Right stick", usesButtonBit = false),
    Dpad("D-pad", usesButtonBit = false),
    LeftTrigger("LT", usesButtonBit = false),
    RightTrigger("RT", usesButtonBit = false),
    Guide("Home"),
    ;

    val buttonBit: Int
        get() = if (usesButtonBit) 1 shl ordinal else 0
}

enum class GamepadDirection {
    Up,
    UpRight,
    Right,
    DownRight,
    Down,
    DownLeft,
    Left,
    UpLeft,
    Center,
}

data class GamepadStick(
    val x: Float = 0f,
    val y: Float = 0f,
) {
    internal fun adjusted(profile: GamepadProfile): GamepadStick {
        val magnitude = hypot(x, y)
        if (magnitude <= profile.deadZone) return GamepadStick()
        val strength = (magnitude.coerceAtMost(1f) - profile.deadZone) / (1f - profile.deadZone)
        val scale = (strength.pow(profile.curve) * profile.sensitivity).coerceAtMost(1f) / magnitude
        return GamepadStick(x * scale, y * scale)
    }

    internal fun direction(): GamepadDirection {
        if (hypot(x, y) < DPAD_DEAD_ZONE) return GamepadDirection.Center
        val directions = GamepadDirection.Center.ordinal
        val segment = (atan2(x, -y) / (2 * PI / directions)).roundToInt()
        return GamepadDirection.entries[(segment + directions) % directions]
    }
}

data class GamepadState(
    val buttons: Int = 0,
    val left: GamepadStick = GamepadStick(),
    val right: GamepadStick = GamepadStick(),
    val dpad: GamepadDirection = GamepadDirection.Center,
    val leftTrigger: Float = 0f,
    val rightTrigger: Float = 0f,
) {
    internal fun withInput(
        control: GamepadControl,
        touch: GamepadStick?,
        profile: GamepadProfile,
    ): GamepadState {
        val sample = touch ?: GamepadStick()
        return when (val output = profile.outputFor(control)) {
            GamepadControl.LeftStick, GamepadControl.RightStick -> {
                val wheel = profile.layout == GamepadLayout.Racing && control == GamepadControl.LeftStick
                val stick = if (wheel) sample.copy(y = 0f) else sample
                withStick(output, stick.adjusted(profile))
            }

            GamepadControl.Dpad -> {
                copy(dpad = sample.direction())
            }

            GamepadControl.LeftTrigger -> {
                copy(leftTrigger = touch.triggerPressure())
            }

            GamepadControl.RightTrigger -> {
                copy(rightTrigger = touch.triggerPressure())
            }

            else -> {
                copy(
                    buttons =
                        if (touch ==
                            null
                        ) {
                            buttons and output.buttonBit.inv()
                        } else {
                            buttons or output.buttonBit
                        },
                )
            }
        }
    }

    internal fun withStick(
        control: GamepadControl,
        stick: GamepadStick,
    ): GamepadState = if (control == GamepadControl.LeftStick) copy(left = stick) else copy(right = stick)

    internal fun stick(control: GamepadControl): GamepadStick = if (control == GamepadControl.LeftStick) left else right

    internal fun trigger(control: GamepadControl): Float =
        if (control ==
            GamepadControl.LeftTrigger
        ) {
            leftTrigger
        } else {
            rightTrigger
        }

    fun pressed(control: GamepadControl): Boolean = buttons and control.buttonBit != 0
}

private fun GamepadStick?.triggerPressure(): Float = if (this == null) 0f else ((1f - y) / 2f).coerceIn(0f, 1f)
