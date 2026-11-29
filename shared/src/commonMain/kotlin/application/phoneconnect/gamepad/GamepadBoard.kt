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
internal fun GamepadBoard(
    profile: GamepadProfile,
    input: GamepadState,
    selection: GamepadControl?,
    modifier: Modifier,
    cutouts: List<IntRect>,
    optionsLabel: String,
    actions: GamepadBoardActions,
) {
    val skin = gamepadSkins[profile.layout]
    val ps5 = profile.layout == GamepadLayout.PlayStation
    val frame = if (ps5) modifier.border(1.dp, Color(0xFF666666), RoundedCornerShape(24.dp)) else modifier
    BoxWithConstraints(frame.fillMaxHeight()) {
        val board = DpSize(maxWidth, maxHeight)
        val screen = Size(maxWidth.value, maxHeight.value)
        val available = gamepadAvailableBounds(screen)
        val cameraBounds = gamepadCameraBounds(cutouts)
        val options =
            Rect(Offset(available.left, available.bottom - OPTIONS_SIZE), Size(OPTIONS_SIZE, OPTIONS_SIZE))
                .fitControl(available, cameraBounds)
        val edges = cameraBounds + options.inflate(EDGE_CLEARANCE)
        val touchpad = if (ps5) playStationTouchpadBounds(screen, available, edges) else null
        val exclusions = edges + listOfNotNull(touchpad?.inflate(EDGE_CLEARANCE))
        val positions =
            remember(profile, screen, available, exclusions) { profile.visibleBounds(screen, available, exclusions) }
        if (touchpad != null) {
            val gesture =
                if (selection ==
                    null
                ) {
                    playTouchpad(actions.onTouchpadMove, actions.onTouchpadPress)
                } else {
                    Modifier
                }
            PlayStationArtwork(board, touchpad.controlModifier().then(gesture))
        }
        for (control in GamepadControl.entries) {
            val bounds = positions[control] ?: continue
            key(control) {
                val positioned = bounds.controlModifier()
                val interactions = gamepadControlInteraction(profile, control, selection, board, actions)
                GamepadControlFace(profile, input, selection, skin, control, positioned.then(interactions))
            }
        }
        GamepadMenuHandle(
            optionsLabel,
            skin?.accent ?: MaterialTheme.colorScheme.onSurface,
            actions.onOptions,
            options.controlModifier().zIndex(2f),
        )
    }
}

@Composable
private fun GamepadMenuHandle(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    Box(
        modifier
            .background(color.copy(alpha = 0.10f), RoundedCornerShape(16.dp))
            .semantics { contentDescription = label }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val step = size.height / 4
            for (index in 1..MENU_DOT_COUNT) {
                drawCircle(color, radius = size.width / 12, center = Offset(center.x, step * index))
            }
        }
    }
}

private fun Rect.controlModifier(): Modifier = Modifier.absoluteOffset(left.dp, top.dp).size(width.dp, height.dp)

internal fun GamepadControl.isStick(): Boolean = this == GamepadControl.LeftStick || this == GamepadControl.RightStick

internal val faceButtons = setOf(GamepadControl.A, GamepadControl.B, GamepadControl.X, GamepadControl.Y)

@Composable
private fun gamepadAvailableBounds(screen: Size): Rect {
    val gestures = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    return with(LocalDensity.current) {
        val halfWidth = screen.width / 2
        val halfHeight = screen.height / 2
        Rect(
            maxOf(EDGE_CLEARANCE, gestures.getLeft(this, direction).toDp().value).coerceAtMost(halfWidth),
            maxOf(EDGE_CLEARANCE, gestures.getTop(this).toDp().value).coerceAtMost(halfHeight),
            screen.width -
                maxOf(EDGE_CLEARANCE, gestures.getRight(this, direction).toDp().value).coerceAtMost(halfWidth),
            screen.height -
                maxOf(EDGE_CLEARANCE, gestures.getBottom(this).toDp().value).coerceAtMost(halfHeight),
        )
    }
}

@Composable
private fun gamepadCameraBounds(cutouts: List<IntRect>): List<Rect> =
    with(LocalDensity.current) {
        cutouts.map { cutout ->
            Rect(
                cutout.left.toDp().value,
                cutout.top.toDp().value,
                cutout.right.toDp().value,
                cutout.bottom.toDp().value,
            ).inflate(EDGE_CLEARANCE)
        }
    }

private fun playStationTouchpadBounds(
    screen: Size,
    available: Rect,
    edges: List<Rect>,
): Rect {
    val scale = minOf(screen.width / 360f, screen.height / 195f)
    val size = Size(scale * 88f, scale * 32f)
    val origin = Offset((screen.width - size.width) / 2, screen.height * (32f / 195f) - size.height / 2)
    return Rect(origin, size).fitControl(available, edges)
}

@Composable
private fun GamepadControlFace(
    profile: GamepadProfile,
    input: GamepadState,
    selection: GamepadControl?,
    skin: GamepadSkin?,
    control: GamepadControl,
    modifier: Modifier,
) {
    val ps5 = profile.layout == GamepadLayout.PlayStation
    if (skin == null) {
        CustomControlFace(control, input, selection == control, modifier)
    } else if (control == GamepadControl.Guide) {
        ControllerHome(
            skin,
            ps5,
            input.pressed(control),
            selection == control,
            modifier,
        )
    } else {
        val layer = if (control.isStick() || control == GamepadControl.Dpad) 0f else 1f
        ReferenceControlFace(
            control,
            profile,
            skin,
            input,
            selection == control,
            modifier.zIndex(layer),
        )
    }
}

internal data class GamepadBoardActions(
    val onOptions: () -> Unit,
    val onInput: (GamepadControl, GamepadStick?) -> Unit,
    val onTouchpadMove: (GamepadStick?) -> Unit,
    val onTouchpadPress: (Boolean) -> Unit,
    val onSelect: (GamepadControl) -> Unit,
    val onMove: (GamepadControl, Float, Float, Float) -> Unit,
)

private const val EDGE_CLEARANCE = 4f
private const val OPTIONS_SIZE = 48f
private const val MENU_DOT_COUNT = 3

@Composable
private fun gamepadControlInteraction(
    profile: GamepadProfile,
    control: GamepadControl,
    selection: GamepadControl?,
    board: DpSize,
    actions: GamepadBoardActions,
): Modifier =
    if (selection != null) {
        editInteraction(control, board, actions.onSelect, actions.onMove)
    } else {
        playInteraction(control, profile.layout, stickTapFor(profile, control), actions.onInput)
    }
