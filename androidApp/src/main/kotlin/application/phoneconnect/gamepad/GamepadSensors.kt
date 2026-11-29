package application.phoneconnect.gamepad

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow

private const val SAMPLE_NANOS = 20_000_000L
private const val GRAVITY_FILTER_NANOS = 120_000_000f

internal class GamepadSensors(
    context: Context,
    private val profiles: GamepadProfiles,
    private val displayRotation: () -> Int,
) : GamepadMotionSource {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val gameRotation = manager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
    private val worldRotation =
        manager
            ?.takeIf { it.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null }
            ?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gravitySensor =
        manager?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val steeringSensor = gameRotation ?: worldRotation ?: gravitySensor
    private val aimingSensor = worldRotation ?: gameRotation
    private val recenterRequested = mutableSetOf<GamepadMotionMode>()
    private var aimingCenter = worldRotation?.let { profiles.aimingCenter() }

    override val modes: Set<GamepadMotionMode> =
        buildSet {
            if (steeringSensor != null) add(GamepadMotionMode.Steering)
            if (aimingSensor != null) add(GamepadMotionMode.Aiming)
        }

    override fun recenter(mode: GamepadMotionMode) {
        recenterRequested.add(mode)
    }

    override fun samples(mode: GamepadMotionMode): Flow<GamepadMotionAngles?> =
        callbackFlow {
            val sensor =
                when (mode) {
                    GamepadMotionMode.Steering -> steeringSensor
                    GamepadMotionMode.Aiming -> aimingSensor
                    GamepadMotionMode.Touch -> null
                }
            if (manager == null || sensor == null) {
                close()
                return@callbackFlow
            }
            val useRotation = sensor != gravitySensor
            val axes = FloatArray(if (useRotation) ROTATION_MATRIX_SIZE else MOTION_AXIS_COUNT)
            val gravity = FloatArray(MOTION_AXIS_COUNT)
            var screenRotation = displayRotation()
            var calibration = newCalibration(mode, screenRotation)
            var lastTimestamp = 0L
            val listener =
                object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val rotation = displayRotation()
                        if (rotation != screenRotation) {
                            screenRotation = rotation
                            lastTimestamp = 0L
                            calibration = newCalibration(mode, screenRotation)
                        }
                        val interval = event.timestamp - lastTimestamp
                        if (lastTimestamp != 0L && interval in 0L until SAMPLE_NANOS) return
                        if (useRotation) {
                            SensorManager.getRotationMatrixFromVector(axes, event.values)
                            if (mode == GamepadMotionMode.Aiming && captureAimingCenter(axes)) {
                                calibration = newCalibration(mode, screenRotation)
                            }
                        } else {
                            val weight =
                                if (sensor.type == Sensor.TYPE_ACCELEROMETER && lastTimestamp != 0L && interval > 0L) {
                                    interval / (GRAVITY_FILTER_NANOS + interval)
                                } else {
                                    1f
                                }
                            for (axis in gravity.indices) {
                                gravity[axis] += weight * (event.values[axis] - gravity[axis])
                            }
                            gravity.copyInto(axes)
                        }
                        lastTimestamp = event.timestamp
                        if (mode == GamepadMotionMode.Steering && recenterRequested.remove(mode)) {
                            calibration = MotionCalibration()
                        }
                        remapToScreen(axes, screenRotation)
                        trySend(if (useRotation) calibration.orientation(axes, mode) else calibration.gravity(axes))
                    }

                    override fun onAccuracyChanged(
                        sensor: Sensor,
                        accuracy: Int,
                    ) = Unit
                }
            if (!manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)) {
                close()
                return@callbackFlow
            }
            awaitClose { manager.unregisterListener(listener) }
        }.buffer(Channel.CONFLATED)

    private fun newCalibration(
        mode: GamepadMotionMode,
        rotation: Int,
    ): MotionCalibration {
        val center = aimingCenter?.takeIf { mode == GamepadMotionMode.Aiming }
        return MotionCalibration(center?.copyOf()?.also { remapToScreen(it, rotation) })
    }

    private fun captureAimingCenter(axes: FloatArray): Boolean {
        if (axes.any { !it.isFinite() }) return false
        val recentered = recenterRequested.remove(GamepadMotionMode.Aiming)
        val capture = aimingCenter == null || recentered
        if (capture) {
            aimingCenter = axes.copyOf()
            // The game rotation sensor can reset its heading when restarted.
            if (recentered && worldRotation != null) profiles.saveAimingCenter(axes)
        }
        return capture
    }
}
