package application.phoneconnect.gamepad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.draggable2D
import androidx.compose.foundation.gestures.rememberDraggable2DState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val PERCENT = 100

@Composable
internal fun ProfileEditor(
    profile: GamepadProfile,
    selected: GamepadControl,
    onSelect: (GamepadControl) -> Unit,
    onEdit: (GamepadProfile) -> Unit,
    cancel: () -> Unit,
    save: () -> Unit,
    hide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val placement = profile.placement(selected)
    BoxWithConstraints(modifier, contentAlignment = AbsoluteAlignment.CenterRight) {
        val width = minOf(248.dp, maxWidth)
        val height = maxHeight * 0.82f
        val travelX = with(LocalDensity.current) { (maxWidth - width).toPx() }
        val travelY = with(LocalDensity.current) { (maxHeight - height).toPx() / 2f }
        var offset by remember { mutableStateOf(Offset.Zero) }

        fun Offset.inBounds() = Offset(x.coerceIn(-travelX, 0f), y.coerceIn(-travelY, travelY))
        val drag = rememberDraggable2DState { delta -> offset = (offset.inBounds() + delta).inBounds() }
        Surface(
            Modifier
                .absoluteOffset {
                    val position = offset.inBounds()
                    IntOffset(position.x.roundToInt(), position.y.roundToInt())
                }.size(width, height),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 8.dp,
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.weight(1f).height(48.dp).draggable2D(drag, startDragImmediately = true),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text("Edit profile", style = MaterialTheme.typography.titleMedium)
                    }
                    TextButton(hide) { Text("Hide") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Drag the title to move this panel. Drag a control to move it.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    TextButton(
                        onClick = { onEdit(profile.restoreLayout()) },
                        enabled = profile.overrides.isNotEmpty(),
                    ) {
                        Text("Restore layout")
                    }
                    ControlMenu(profile.layout, selected, onSelect)
                    if (profile.layout == GamepadLayout.Racing && selected.outputChoices().size > 1) {
                        RacingOutputMenu(selected, profile.outputFor(selected)) { onEdit(profile.bind(selected, it)) }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Visible")
                        Switch(
                            placement.visible,
                            { onEdit(profile.updatePlacement(selected, placement.copy(visible = it))) },
                        )
                    }
                    ProfileSlider("Control size", placement.size, GamepadProfile.controlSizes) {
                        onEdit(profile.updatePlacement(selected, placement.copy(size = it)))
                    }
                    ProfileSlider(
                        "Motion range",
                        profile.motionRange,
                        GamepadProfile.motionRanges,
                        "${profile.motionRange.roundToInt()}°",
                    ) {
                        onEdit(profile.copy(motionRange = it))
                    }
                    ProfileSlider("Sensitivity", profile.sensitivity, GamepadProfile.sensitivities) {
                        onEdit(profile.copy(sensitivity = it))
                    }
                    ProfileSlider("Dead zone", profile.deadZone, GamepadProfile.deadZones) {
                        onEdit(profile.copy(deadZone = it))
                    }
                    ProfileSlider("Response curve", profile.curve, GamepadProfile.responseCurves) {
                        onEdit(profile.copy(curve = it))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(cancel) { Text("Cancel") }
                    Spacer(Modifier.weight(1f))
                    Button(save) { Text("Save profile") }
                }
            }
        }
    }
}

@Composable
private fun RacingOutputMenu(
    control: GamepadControl,
    output: GamepadControl,
    select: (GamepadControl) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text("Xbox output · ${output.label}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            control.outputChoices().forEach { choice ->
                DropdownMenuItem(
                    text = { Text(choice.label) },
                    onClick = {
                        open = false
                        select(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun ControlMenu(
    layout: GamepadLayout,
    selected: GamepadControl,
    onSelect: (GamepadControl) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }) { Text(selected.displayLabel(layout)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            GamepadControl.entries.forEach { control ->
                DropdownMenuItem(text = { Text(control.displayLabel(layout)) }, onClick = {
                    open = false
                    onSelect(control)
                })
            }
        }
    }
}

@Composable
private fun ProfileSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    formattedValue: String = "${(value * PERCENT).roundToInt()}%",
    onChange: (Float) -> Unit,
) {
    Text("$label $formattedValue", style = MaterialTheme.typography.labelMedium)
    Slider(value = value, onValueChange = onChange, modifier = Modifier.height(36.dp), valueRange = range)
}
