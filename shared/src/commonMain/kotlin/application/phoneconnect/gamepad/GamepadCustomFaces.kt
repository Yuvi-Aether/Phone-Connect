package application.phoneconnect.gamepad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import application.phoneconnect.control.unbufferedTouchInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

@Composable
internal fun CustomControlFace(
    control: GamepadControl,
    input: GamepadState,
    selected: Boolean,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val pressed = input.pressed(control)
    Surface(
        modifier,
        shape = if (control.isStick() || control in faceButtons) CircleShape else MaterialTheme.shapes.medium,
        color = if (pressed) colors.primaryContainer else colors.surfaceContainerHighest,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        when (control) {
            GamepadControl.LeftStick, GamepadControl.RightStick -> {
                StickFace(input.stick(control))
            }

            GamepadControl.Dpad -> {
                DirectionFace(input.dpad)
            }

            GamepadControl.LeftTrigger, GamepadControl.RightTrigger -> {
                ButtonFace(
                    control.label,
                    pressed,
                    input.trigger(control),
                )
            }

            else -> {
                ButtonFace(control.label, pressed)
            }
        }
    }
}

@Composable
private fun ButtonFace(
    name: String,
    pressed: Boolean,
    pressure: Float = 0f,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (pressure > 0f) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(pressure)
                    .background(colors.primaryContainer),
            )
        }
        Text(
            name,
            color = if (pressed) colors.onPrimaryContainer else colors.onSurface,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

@Composable
private fun StickFace(stick: GamepadStick) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val radius = size.minDimension / 2f
        drawCircle(colors.outlineVariant, radius * STICK_RIM_RADIUS, style = Stroke(width = 2.dp.toPx()))
        val thumb = center + Offset(stick.x, stick.y) * (radius * THUMB_TRAVEL)
        drawCircle(colors.primaryContainer, radius * THUMB_RADIUS, thumb)
        drawCircle(colors.primary, radius * THUMB_MARKER_RADIUS, thumb)
    }
}

@Composable
private fun DirectionFace(direction: GamepadDirection) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.fillMaxSize()) {
        val arm = size.minDimension * 0.72f
        val thickness = arm / 3f
        drawRoundRect(
            colors.outlineVariant,
            center - Offset(arm / 2, thickness / 2),
            Size(arm, thickness),
            CornerRadius(5.dp.toPx()),
        )
        drawRoundRect(
            colors.outlineVariant,
            center - Offset(thickness / 2, arm / 2),
            Size(thickness, arm),
            CornerRadius(5.dp.toPx()),
        )
        if (direction != GamepadDirection.Center) {
            val segment = direction.ordinal - GamepadDirection.Right.ordinal
            val angle = segment * (2 * PI.toFloat() / GamepadDirection.Center.ordinal)
            val point = center + Offset(cos(angle), sin(angle)) * (arm * 0.37f)
            drawCircle(colors.primary, thickness * DIRECTION_MARKER_RADIUS, point)
        }
    }
}

private const val STICK_RIM_RADIUS = 0.81f
private const val DIRECTION_MARKER_RADIUS = 0.36f
private const val THUMB_TRAVEL = 0.41f
private const val THUMB_RADIUS = 0.35f
private const val THUMB_MARKER_RADIUS = 0.12f
