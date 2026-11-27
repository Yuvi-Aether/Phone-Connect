package application.phoneconnect.gamepad

import android.content.Context
import androidx.core.content.edit

internal class GamepadProfiles(
    context: Context,
) {
    private val preferences = context.getSharedPreferences("gamepad_profiles", Context.MODE_PRIVATE)

    fun initial(): GamepadProfile {
        val name = preferences.getString("layout", null)
        return read(GamepadLayout.entries.firstOrNull { it.name == name } ?: GamepadLayout.Racing)
    }

    fun select(layout: GamepadLayout): GamepadProfile {
        preferences.edit().putString("layout", layout.name).apply()
        return read(layout)
    }

    fun aimingCenter(): FloatArray? =
        preferences
            .getString("aimingCenter", null)
            ?.split(',')
            ?.takeIf { it.size == 9 }
            ?.let { entries -> FloatArray(9) { entries[it].toFloatOrNull() ?: Float.NaN } }
            ?.takeIf { it.all(Float::isFinite) }

    fun saveAimingCenter(center: FloatArray) {
        preferences.edit { putString("aimingCenter", center.joinToString(",")) }
    }

    private fun read(layout: GamepadLayout): GamepadProfile {
        val defaults = GamepadProfile(layout)
        val prefix = layout.name
        val overrides =
            GamepadControl.entries
                .mapNotNull { control ->
                    val key = "$prefix.${control.name}"
                    if (!preferences.contains("$key.x")) return@mapNotNull null
                    val original = defaults.placement(control)
                    control to
                        original.copy(
                            x = number("$key.x", original.x, 0f..1f),
                            y = number("$key.y", original.y, 0f..1f),
                            size = number("$key.size", original.size, GamepadProfile.controlSizes),
                            visible = preferences.getBoolean("$key.visible", original.visible),
                        )
                }.toMap()
        val motionMode = preferences.getString("$prefix.motionMode", null)
        val profile =
            GamepadProfile(
                layout = layout,
                overrides = overrides,
                sensitivity = number("$prefix.sensitivity", defaults.sensitivity, GamepadProfile.sensitivities),
                deadZone = number("$prefix.deadZone", defaults.deadZone, GamepadProfile.deadZones),
                curve = number("$prefix.curve", defaults.curve, GamepadProfile.responseCurves),
                motionMode = GamepadMotionMode.entries.firstOrNull { it.name == motionMode } ?: defaults.motionMode,
                motionRange = number("$prefix.motionRange", defaults.motionRange, GamepadProfile.motionRanges),
            )
        if (layout != GamepadLayout.Racing) return profile
        return GamepadControl.entries.fold(profile) { current, control ->
            val name = preferences.getString("$prefix.${control.name}.output", null)
            val output = GamepadControl.entries.firstOrNull { it.name == name }
            if (output != null) current.bind(control, output) else current
        }
    }

    fun save(profile: GamepadProfile) {
        val prefix = profile.layout.name
        val editor =
            preferences
                .edit()
                .putFloat("$prefix.sensitivity", profile.sensitivity)
                .putFloat("$prefix.deadZone", profile.deadZone)
                .putFloat("$prefix.curve", profile.curve)
                .putString("$prefix.motionMode", profile.motionMode.name)
                .putFloat("$prefix.motionRange", profile.motionRange)
        if (profile.layout == GamepadLayout.Racing) {
            GamepadControl.entries.forEach { control ->
                val key = "$prefix.${control.name}.output"
                val output = profile.outputFor(control)
                if (output == control) editor.remove(key) else editor.putString(key, output.name)
            }
        }
        GamepadControl.entries.forEach { control ->
            val key = "$prefix.${control.name}"
            val placement = profile.overrides[control]
            if (placement == null) {
                editor
                    .remove("$key.x")
                    .remove("$key.y")
                    .remove("$key.size")
                    .remove("$key.visible")
            } else {
                editor
                    .putFloat("$key.x", placement.x)
                    .putFloat("$key.y", placement.y)
                    .putFloat("$key.size", placement.size)
                    .putBoolean("$key.visible", placement.visible)
            }
        }
        editor.apply()
    }

    private fun number(
        key: String,
        fallback: Float,
        range: ClosedFloatingPointRange<Float>,
    ): Float = preferences.getFloat(key, fallback).takeIf(Float::isFinite)?.coerceIn(range) ?: fallback
}
