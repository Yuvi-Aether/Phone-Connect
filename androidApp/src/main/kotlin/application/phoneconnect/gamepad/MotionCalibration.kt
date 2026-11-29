package application.phoneconnect.gamepad

import android.view.Surface
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val MIN_SCREEN_GRAVITY = 0.25f
internal const val MOTION_AXIS_COUNT = 3
internal const val ROTATION_MATRIX_SIZE = MOTION_AXIS_COUNT * MOTION_AXIS_COUNT
private const val RADIANS_TO_DEGREES = 180.0 / PI

internal class MotionCalibration(
    initialOrientation: FloatArray? = null,
) {
    private var neutralOrientation = initialOrientation?.copyOf()
    private var neutralTilt: Float? = null

    fun orientation(
        matrix: FloatArray,
        mode: GamepadMotionMode,
    ): GamepadMotionAngles? {
        if (matrix.any { !it.isFinite() }) return null
        val neutral = neutralOrientation ?: matrix.copyOf().also { neutralOrientation = it }

        // Columns are screen axes in world coordinates, so these dot products measure motion around the neutral grip.
        fun relative(
            row: Int,
            column: Int,
        ): Float =
            neutral[row] * matrix[column] +
                neutral[row + MOTION_AXIS_COUNT] * matrix[column + MOTION_AXIS_COUNT] +
                neutral[row + 2 * MOTION_AXIS_COUNT] * matrix[column + 2 * MOTION_AXIS_COUNT]

        return when (mode) {
            GamepadMotionMode.Steering -> {
                val angle = atan2(relative(0, 1) - relative(1, 0), relative(0, 0) + relative(1, 1))
                GamepadMotionAngles(angle.degrees())
            }

            GamepadMotionMode.Aiming -> {
                val x = relative(0, 2)
                val y = relative(1, 2)
                val z = relative(2, 2)
                GamepadMotionAngles(atan2(-x, z).degrees(), atan2(y, hypot(x, z)).degrees())
            }

            GamepadMotionMode.Touch -> {
                null
            }
        }
    }

    fun gravity(screen: FloatArray): GamepadMotionAngles? {
        if (screen.any { !it.isFinite() }) return null
        val acrossScreen = hypot(screen[0], screen[1])
        val gravity = hypot(acrossScreen, screen[2])
        return if (gravity == 0f || acrossScreen < gravity * MIN_SCREEN_GRAVITY) {
            null
        } else {
            val angle = atan2(-screen[0], screen[1])
            val neutral = neutralTilt ?: angle.also { neutralTilt = it }
            val delta = angle - neutral
            GamepadMotionAngles(atan2(sin(delta), cos(delta)).degrees())
        }
    }
}

/** Remaps each three-component row from the sensor's natural axes to current display axes. */
internal fun remapToScreen(
    values: FloatArray,
    rotation: Int,
) {
    for (index in values.indices step MOTION_AXIS_COUNT) {
        val x = values[index]
        val y = values[index + 1]
        when (rotation) {
            Surface.ROTATION_90 -> {
                values[index] = -y
                values[index + 1] = x
            }

            Surface.ROTATION_180 -> {
                values[index] = -x
                values[index + 1] = -y
            }

            Surface.ROTATION_270 -> {
                values[index] = y
                values[index + 1] = -x
            }
        }
    }
}

private fun Float.degrees(): Float = (this * RADIANS_TO_DEGREES).toFloat()
