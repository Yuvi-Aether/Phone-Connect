package application.phoneconnect.gamepad

import android.view.Surface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class MotionCalibrationTest {
    @Test
    fun clockwiseAndCounterclockwiseAreConsistentInBothLandscapeRotations() {
        for ((rotation, naturalAngle) in listOf(Surface.ROTATION_90 to -90f, Surface.ROTATION_270 to 90f)) {
            val calibration = MotionCalibration()

            fun steer(offset: Float): Float {
                val axes = clockwise(naturalAngle + offset)
                remapToScreen(axes, rotation)
                return assertNotNull(calibration.orientation(axes, GamepadMotionMode.Steering)).horizontal
            }
            assertEquals(0f, steer(0f), absoluteTolerance = 0.001f)
            assertEquals(30f, steer(30f), absoluteTolerance = 0.001f)
            assertEquals(-30f, steer(-30f), absoluteTolerance = 0.001f)
            assertEquals(0f, steer(0f), absoluteTolerance = 0.001f)
        }
    }

    @Test
    fun aimingUsesRelativeYawAndPitchAndIgnoresSteering() {
        val calibration = MotionCalibration()

        fun aim(axes: FloatArray) = assertNotNull(calibration.orientation(axes, GamepadMotionMode.Aiming))
        val (sine, cosine) = sinCos(30f)
        assertEquals(0f, aim(clockwise(0f)).horizontal, absoluteTolerance = 0.001f)
        val right = aim(floatArrayOf(cosine, 0f, -sine, 0f, 1f, 0f, sine, 0f, cosine))
        assertEquals(30f, right.horizontal, absoluteTolerance = 0.001f)
        assertEquals(0f, right.vertical, absoluteTolerance = 0.001f)
        val up = aim(floatArrayOf(1f, 0f, 0f, 0f, cosine, -sine, 0f, sine, cosine))
        assertEquals(-30f, up.vertical, absoluteTolerance = 0.001f)
        assertEquals(0f, up.horizontal, absoluteTolerance = 0.001f)
        val wheelTurn = aim(clockwise(30f))
        assertEquals(0f, wheelTurn.horizontal, absoluteTolerance = 0.001f)
        assertEquals(0f, wheelTurn.vertical, absoluteTolerance = 0.001f)
    }

    @Test
    fun restoredAimingCenterIsUsedBeforeTheFirstLiveSample() {
        fun yaw(angle: Float): FloatArray {
            val (sine, cosine) = sinCos(angle)
            return floatArrayOf(cosine, 0f, -sine, 0f, 1f, 0f, sine, 0f, cosine)
        }
        val savedCenter = yaw(15f)
        repeat(2) {
            val calibration = MotionCalibration(savedCenter)
            val moved = assertNotNull(calibration.orientation(yaw(45f), GamepadMotionMode.Aiming))
            assertEquals(30f, moved.horizontal, absoluteTolerance = 0.001f)
            val centered = assertNotNull(calibration.orientation(yaw(15f), GamepadMotionMode.Aiming))
            assertEquals(0f, centered.horizontal, absoluteTolerance = 0.001f)
        }
    }

    @Test
    fun accelerometerSteeringReentersAtNeutralAndRejectsFlatMotion() {
        val calibration = MotionCalibration()
        val flat = floatArrayOf(0f, 0f, 9.8f)
        assertNull(calibration.gravity(flat))
        for (rotation in listOf(Surface.ROTATION_90, Surface.ROTATION_270)) {
            val sign = if (rotation == Surface.ROTATION_90) 1f else -1f
            val (sine, cosine) = sinCos(30f)
            val upright = floatArrayOf(sign, 0f, 0f).apply { remapToScreen(this, rotation) }
            val tilted = floatArrayOf(sign * cosine, sign * sine, 0f).apply { remapToScreen(this, rotation) }
            assertEquals(0f, assertNotNull(calibration.gravity(upright)).horizontal, absoluteTolerance = 0.001f)
            assertEquals(30f, assertNotNull(calibration.gravity(tilted)).horizontal, absoluteTolerance = 0.001f)
            val recentered = MotionCalibration()
            assertEquals(0f, assertNotNull(recentered.gravity(tilted)).horizontal, absoluteTolerance = 0.001f)
            assertEquals(-30f, assertNotNull(recentered.gravity(upright)).horizontal, absoluteTolerance = 0.001f)
        }
    }

    private fun clockwise(angle: Float): FloatArray {
        val (sine, cosine) = sinCos(angle)
        return floatArrayOf(cosine, sine, 0f, -sine, cosine, 0f, 0f, 0f, 1f)
    }

    private fun sinCos(angle: Float): Pair<Float, Float> {
        val rad = angle * PI / 180.0
        return sin(rad).toFloat() to cos(rad).toFloat()
    }
}
