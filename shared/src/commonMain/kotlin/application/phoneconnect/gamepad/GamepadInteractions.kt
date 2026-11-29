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

internal fun stickTapFor(
    profile: GamepadProfile,
    control: GamepadControl,
): GamepadControl? {
    val supported = profile.layout == GamepadLayout.Xbox || profile.layout == GamepadLayout.PlayStation
    val click =
        when (control) {
            GamepadControl.LeftStick -> GamepadControl.LeftClick
            GamepadControl.RightStick -> GamepadControl.RightClick
            else -> null
        }
    return click?.takeIf { supported && !profile.placement(it).visible }
}

@Composable
internal fun editInteraction(
    control: GamepadControl,
    board: DpSize,
    onSelect: (GamepadControl) -> Unit,
    onMove: (GamepadControl, Float, Float, Float) -> Unit,
): Modifier {
    val select by rememberUpdatedState(onSelect)
    val move by rememberUpdatedState(onMove)
    return Modifier.clickable { select(control) }.pointerInput(control, board) {
        detectDragGestures(onDragStart = { select(control) }) { change, amount ->
            change.consume()
            move(control, amount.x / board.width.toPx(), amount.y / board.height.toPx(), board.aspectRatio)
        }
    }
}

@Composable
internal fun playInteraction(
    control: GamepadControl,
    layout: GamepadLayout,
    stickTap: GamepadControl?,
    onInput: (GamepadControl, GamepadStick?) -> Unit,
): Modifier {
    val name = control.displayLabel(layout)
    val dispatch by rememberUpdatedState(onInput)
    val scope = rememberCoroutineScope()

    fun pulse(
        target: GamepadControl,
        stick: GamepadStick,
    ): Boolean {
        scope.launch {
            dispatch(target, stick)
            delay(ACCESSIBILITY_PRESS_MILLIS)
            dispatch(target, null)
        }
        return true
    }
    val directional = control.isStick() || control == GamepadControl.Dpad
    return Modifier
        .unbufferedTouchInput(true)
        .semantics {
            contentDescription = name
            role = Role.Button
            if (directional) {
                customActions =
                    buildList {
                        add(CustomAccessibilityAction("Left") { pulse(control, GamepadStick(x = -1f)) })
                        add(CustomAccessibilityAction("Right") { pulse(control, GamepadStick(x = 1f)) })
                        add(CustomAccessibilityAction("Up") { pulse(control, GamepadStick(y = -1f)) })
                        add(CustomAccessibilityAction("Down") { pulse(control, GamepadStick(y = 1f)) })
                        stickTap?.let { click ->
                            add(
                                CustomAccessibilityAction(
                                    "Press ${click.displayLabel(layout)}",
                                ) { pulse(click, GamepadStick()) },
                            )
                        }
                    }
            } else {
                onClick("Press $name") { pulse(control, GamepadStick(y = -1f)) }
            }
        }.gamepadPointerInput(control, stickTap, { target, sample -> dispatch(target, sample) }, ::pulse)
}

private fun Modifier.gamepadPointerInput(
    control: GamepadControl,
    stickTap: GamepadControl?,
    dispatch: (GamepadControl, GamepadStick?) -> Unit,
    pulse: (GamepadControl, GamepadStick) -> Boolean,
): Modifier =
    pointerInput(control) {
        awaitEachGesture {
            val finger = awaitFirstDown()
            finger.consume()

            fun sample(position: Offset): GamepadStick =
                GamepadStick(
                    (2f * position.x / size.width - 1f).coerceIn(-1f, 1f),
                    (2f * position.y / size.height - 1f).coerceIn(-1f, 1f),
                )
            val start = sample(finger.position)
            var centerTap = stickTap != null && hypot(start.x, start.y) <= STICK_TAP_RADIUS
            var change = finger
            try {
                do {
                    dispatch(control, sample(change.position))
                    val next = awaitPointerEvent().changes.firstOrNull { it.id == finger.id } ?: break
                    if ((next.position - finger.position).getDistance() >
                        viewConfiguration.touchSlop
                    ) {
                        centerTap = false
                    }
                    change = next
                    change.consume()
                } while (change.pressed)
            } finally {
                dispatch(control, null)
            }
            val releasedInTime =
                !change.pressed &&
                    change.uptimeMillis - finger.uptimeMillis <= STICK_TAP_MILLIS
            if (stickTap != null && centerTap && releasedInTime) {
                pulse(stickTap, GamepadStick())
            }
        }
    }

private const val STICK_TAP_RADIUS = 0.30f
private const val STICK_TAP_MILLIS = 200L
private const val ACCESSIBILITY_PRESS_MILLIS = 80L

private val DpSize.aspectRatio: Float
    get() = if (height > 0.dp) width / height else PLAYSTATION_REFERENCE_ASPECT
