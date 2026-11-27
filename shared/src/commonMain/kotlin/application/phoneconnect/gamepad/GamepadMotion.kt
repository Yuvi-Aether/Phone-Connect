package application.phoneconnect.gamepad

import kotlinx.coroutines.flow.Flow

enum class GamepadMotionMode(
    val label: String,
    internal val control: GamepadControl? = null,
) {
    Touch("Touch only"),
    Steering("Tilt steering", GamepadControl.LeftStick),
    Aiming("Gyro aiming", GamepadControl.RightStick),
}

data class GamepadMotionAngles(
    val horizontal: Float,
    val vertical: Float = 0f,
)

interface GamepadMotionSource {
    val modes: Set<GamepadMotionMode>

    /** Stops sampling when collection ends. */
    fun samples(mode: GamepadMotionMode): Flow<GamepadMotionAngles?>

    /** Makes the next usable sample the neutral position for this mode. */
    fun recenter(mode: GamepadMotionMode)
}

internal class GamepadInput(
    private val profile: GamepadProfile,
) {
    private val motionControl = profile.motionMode.control
    private var touchState = GamepadState()
    private var motionStick: GamepadStick? = null
    private var touchingMotionControl = false
    private var touchingRightStick = false
    private var touchpadStick: GamepadStick? = null
    private var touchpadPressed = false

    fun touch(
        control: GamepadControl,
        sample: GamepadStick?,
    ): GamepadState {
        if (control == motionControl) touchingMotionControl = sample != null
        if (control == GamepadControl.RightStick) touchingRightStick = sample != null
        touchState = touchState.withInput(control, sample, profile)
        return output()
    }

    fun motion(angles: GamepadMotionAngles?): GamepadState {
        motionStick =
            angles
                ?.takeIf { it.horizontal.isFinite() && it.vertical.isFinite() }
                ?.let { GamepadStick(it.horizontal / profile.motionRange, it.vertical / profile.motionRange) }
                ?.adjusted(profile)
        return output()
    }

    fun touchpad(sample: GamepadStick?): GamepadState {
        touchpadStick = sample?.adjusted(profile)
        return output()
    }

    fun pressTouchpad(pressed: Boolean): GamepadState {
        touchpadPressed = pressed
        return output()
    }

    private fun output(): GamepadState {
        var state = touchState
        val gyro = motionStick
        if (motionControl != null && gyro != null && !touchingMotionControl) {
            state = state.withStick(profile.outputFor(motionControl), gyro)
        }
        val pad = touchpadStick
        if (pad != null && !touchingRightStick) {
            state = state.copy(right = pad)
        }
        if (touchpadPressed) {
            state = state.copy(buttons = state.buttons or GamepadControl.View.buttonBit)
        }
        return state
    }
}
