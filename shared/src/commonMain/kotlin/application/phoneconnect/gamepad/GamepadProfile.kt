package application.phoneconnect.gamepad

enum class GamepadLayout {
    Xbox,
    PlayStation,
    Custom,
}

data class GamepadPlacement(
    val x: Float,
    val y: Float,
    val size: Float,
    val visible: Boolean = true,
    val aspectRatio: Float? = null,
)

data class GamepadProfile(
    val layout: GamepadLayout,
    val overrides: Map<GamepadControl, GamepadPlacement> = emptyMap(),
    val sensitivity: Float = 1f,
    val deadZone: Float = 0.12f,
    val curve: Float = 1f,
    val motionMode: GamepadMotionMode = GamepadMotionMode.Touch,
    val motionRange: Float = 45f,
) {
    companion object {
        val controlSizes = 0.09f..0.72f
        val sensitivities = 0.50f..2f
        val deadZones = 0f..0.45f
        val responseCurves = 0.50f..2.50f
        val motionRanges = 15f..90f
    }

    fun placement(control: GamepadControl): GamepadPlacement =
        overrides[control]
            ?: referencePlacements[layout]?.get(control)
            ?: customPlacements.getValue(control)

    fun updatePlacement(
        control: GamepadControl,
        placement: GamepadPlacement,
    ): GamepadProfile = copy(overrides = overrides + (control to placement))

    fun restoreLayout(): GamepadProfile = copy(overrides = emptyMap())
}

private val customPlacements =
    mapOf(
        GamepadControl.LeftTrigger to GamepadPlacement(0.09f, 0.12f, 0.21f),
        GamepadControl.LeftBumper to GamepadPlacement(0.23f, 0.12f, 0.17f),
        GamepadControl.RightBumper to GamepadPlacement(0.77f, 0.12f, 0.17f),
        GamepadControl.RightTrigger to GamepadPlacement(0.91f, 0.12f, 0.21f),
        GamepadControl.LeftStick to GamepadPlacement(0.15f, 0.52f, 0.43f),
        GamepadControl.Dpad to GamepadPlacement(0.35f, 0.70f, 0.36f),
        GamepadControl.RightStick to GamepadPlacement(0.65f, 0.68f, 0.40f),
        GamepadControl.LeftClick to GamepadPlacement(0.15f, 0.87f, 0.15f),
        GamepadControl.RightClick to GamepadPlacement(0.74f, 0.91f, 0.15f),
        GamepadControl.View to GamepadPlacement(0.45f, 0.35f, 0.15f),
        GamepadControl.Menu to GamepadPlacement(0.55f, 0.35f, 0.15f),
        GamepadControl.Y to GamepadPlacement(0.85f, 0.37f, 0.19f),
        GamepadControl.X to GamepadPlacement(0.77f, 0.59f, 0.19f),
        GamepadControl.B to GamepadPlacement(0.93f, 0.59f, 0.19f),
        GamepadControl.A to GamepadPlacement(0.85f, 0.81f, 0.19f),
        GamepadControl.Guide to GamepadPlacement(0.50f, 0.56f, 0.12f, visible = false),
    )

internal fun GamepadControl.displayLabel(layout: GamepadLayout): String = layoutLabels[layout]?.get(this) ?: label

private val layoutLabels =
    mapOf(
        GamepadLayout.PlayStation to
            mapOf(
                GamepadControl.LeftClick to "LS click",
                GamepadControl.RightClick to "RS click",
                GamepadControl.Guide to "Guide",
            ),
    )
