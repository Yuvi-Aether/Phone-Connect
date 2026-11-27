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

private const val STICK_RIM_RADIUS = 0.81f
private const val DIRECTION_MARKER_RADIUS = 0.36f
private const val THUMB_TRAVEL = 0.41f
private const val THUMB_RADIUS = 0.35f
private const val THUMB_MARKER_RADIUS = 0.12f
private const val STICK_TAP_RADIUS = 0.30f
private const val STICK_TAP_MILLIS = 200L
private const val EDGE_CLEARANCE = 4f
private const val OPTIONS_SIZE = 48f

@Composable
internal fun GamepadBoard(
    profile: GamepadProfile,
    input: GamepadState,
    selection: GamepadControl?,
    modifier: Modifier,
    cutouts: List<IntRect>,
    optionsLabel: String,
    onOptions: () -> Unit,
    onInput: (GamepadControl, GamepadStick?) -> Unit,
    onTouchpadMove: (GamepadStick?) -> Unit,
    onTouchpadPress: (Boolean) -> Unit,
    onSelect: (GamepadControl) -> Unit,
    onMove: (GamepadControl, Float, Float, Float) -> Unit,
) {
    val skin = gamepadSkins[profile.layout]
    val ps5 = profile.layout == GamepadLayout.PlayStation
    val frame = if (ps5) modifier.border(1.dp, Color(0xFF666666), RoundedCornerShape(24.dp)) else modifier
    BoxWithConstraints(frame.fillMaxHeight()) {
        val board = DpSize(maxWidth, maxHeight)
        val screen = Size(maxWidth.value, maxHeight.value)
        val gestures = WindowInsets.systemGestures
        val direction = LocalLayoutDirection.current
        val available =
            with(LocalDensity.current) {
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
        val cameraBounds =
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
        val options =
            Rect(Offset(available.left, available.bottom - OPTIONS_SIZE), Size(OPTIONS_SIZE, OPTIONS_SIZE))
                .fitControl(available, cameraBounds)
        val edges = cameraBounds + options.inflate(EDGE_CLEARANCE)
        val touchpad =
            if (ps5) {
                val scale = minOf(screen.width / 360f, screen.height / 195f)
                val size = Size(scale * 88f, scale * 32f)
                val origin = Offset((screen.width - size.width) / 2, screen.height * (32f / 195f) - size.height / 2)
                Rect(origin, size).fitControl(available, edges)
            } else {
                null
            }
        val exclusions = edges + listOfNotNull(touchpad?.inflate(EDGE_CLEARANCE))
        val positions =
            remember(profile, screen, available, exclusions) { profile.visibleBounds(screen, available, exclusions) }
        if (touchpad != null) {
            val gesture = if (selection == null) playTouchpad(onTouchpadMove, onTouchpadPress) else Modifier
            PlayStationArtwork(board, touchpad.controlModifier().then(gesture))
        }
        for (control in GamepadControl.entries) {
            val bounds = positions[control] ?: continue
            key(control) {
                val positioned = bounds.controlModifier()
                val stickTap = stickTapFor(profile, control)
                val interactions =
                    if (selection != null) {
                        editInteraction(control, board, onSelect, onMove)
                    } else {
                        playInteraction(control, profile.layout, stickTap, onInput)
                    }
                if (skin == null) {
                    CustomControlFace(control, input, selection == control, positioned.then(interactions))
                } else if (control == GamepadControl.Guide) {
                    ControllerHome(
                        skin,
                        ps5,
                        input.pressed(control),
                        selection == control,
                        positioned.then(interactions),
                    )
                } else {
                    val layer = if (control.isStick() || control == GamepadControl.Dpad) 0f else 1f
                    ReferenceControlFace(
                        control,
                        profile,
                        skin,
                        input,
                        selection == control,
                        positioned.zIndex(layer).then(interactions),
                    )
                }
            }
        }
        GamepadMenuHandle(
            optionsLabel,
            skin?.accent ?: MaterialTheme.colorScheme.onSurface,
            onOptions,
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
            for (index in 1..3) {
                drawCircle(color, radius = size.width / 12, center = Offset(center.x, step * index))
            }
        }
    }
}

private fun Rect.controlModifier(): Modifier = Modifier.absoluteOffset(left.dp, top.dp).size(width.dp, height.dp)

private val DpSize.aspectRatio: Float
    get() = if (height > 0.dp) width / height else PLAYSTATION_REFERENCE_ASPECT

internal fun stickTapFor(
    profile: GamepadProfile,
    control: GamepadControl,
): GamepadControl? {
    if (profile.layout != GamepadLayout.Xbox && profile.layout != GamepadLayout.PlayStation) return null
    val click =
        when (control) {
            GamepadControl.LeftStick -> GamepadControl.LeftClick
            GamepadControl.RightStick -> GamepadControl.RightClick
            else -> return null
        }
    return click.takeUnless { profile.placement(it).visible }
}

@Composable
private fun editInteraction(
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
private fun playInteraction(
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
            delay(80)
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
        }.pointerInput(control) {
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
                if (stickTap != null && centerTap && !change.pressed &&
                    change.uptimeMillis - finger.uptimeMillis <= STICK_TAP_MILLIS
                ) {
                    pulse(stickTap, GamepadStick())
                }
            }
        }
}

@Composable
private fun CustomControlFace(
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

internal fun GamepadControl.isStick(): Boolean = this == GamepadControl.LeftStick || this == GamepadControl.RightStick

internal val faceButtons = setOf(GamepadControl.A, GamepadControl.B, GamepadControl.X, GamepadControl.Y)
