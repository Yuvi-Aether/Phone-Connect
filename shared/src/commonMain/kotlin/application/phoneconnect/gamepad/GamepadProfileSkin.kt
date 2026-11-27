package application.phoneconnect.gamepad

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

internal data class GamepadSkin(
    val panel: Color,
    val edge: Color,
    val button: Color,
    val shoulder: Color,
    val stickWell: Color,
    val stickCap: Color,
    val directionPad: Color,
    val accent: Color,
) {
    fun colorScheme() =
        darkColorScheme(
            primary = accent,
            onPrimary = panel,
            primaryContainer = shoulder,
            onPrimaryContainer = Color.White,
            secondaryContainer = button,
            onSecondaryContainer = Color.White,
            background = panel,
            onBackground = Color.White,
            surface = panel,
            onSurface = Color.White,
            onSurfaceVariant = Color(0xFFD0D5D9),
            surfaceVariant = shoulder,
            surfaceContainerLow = panel,
            surfaceContainer = button,
            surfaceContainerHigh = button,
            surfaceContainerHighest = shoulder,
            outline = edge,
            outlineVariant = edge,
        )
}

internal val gamepadSkins =
    mapOf(
        GamepadLayout.Xbox to GamepadSkin(
            Color(0xFF171A1E), Color(0xFF69727B), Color(0xFF343B43), Color(0xFF353B44),
            Color(0xFF22282E), Color(0xFF404952), Color(0xFF4D555E), Color(0xFF8BD481),
        ),
        GamepadLayout.PlayStation to GamepadSkin(
            Color(0xFF15171D), Color(0xFF707987), Color(0xFF343B46), Color(0xFF3E4653),
            Color(0xFF242933), Color(0xFF525E6E), Color(0xFF454E5C), Color(0xFF8CB9FF),
        ),
        GamepadLayout.Racing to GamepadSkin(
            Color(0xFF171A20), Color(0xFF777777), Color(0xFF343A46), Color(0xFF515967),
            Color(0xFF424B58), Color(0xFF515967), Color(0xFF454E5C), Color(0xFF929BA8),
        ),
    )

private val xboxLetters =
    mapOf(
        GamepadControl.A to Color(0xFF74CE70),
        GamepadControl.B to Color(0xFFF16B69),
        GamepadControl.X to Color(0xFF64A8FF),
        GamepadControl.Y to Color(0xFFF6CE48),
    )

private val playStationFaceColors =
    mapOf(
        GamepadControl.A to Color(0xFF8CB9FF),
        GamepadControl.B to Color(0xFFFF8A8A),
        GamepadControl.X to Color(0xFFE8A4D9),
        GamepadControl.Y to Color(0xFF72D9B1),
    )

@Composable
internal fun ReferenceControlFace(
    control: GamepadControl,
    profile: GamepadProfile,
    skin: GamepadSkin,
    input: GamepadState,
    selected: Boolean,
    modifier: Modifier,
) {
    val layout = profile.layout
    val output = profile.outputFor(control)
    val racing = layout == GamepadLayout.Racing
    val ps5 = layout == GamepadLayout.PlayStation
    val wheel = racing && control == GamepadControl.LeftStick
    val trigger = control == GamepadControl.LeftTrigger || control == GamepadControl.RightTrigger
    val shoulder = trigger || control == GamepadControl.LeftBumper || control == GamepadControl.RightBumper
    val ring = control.isStick() || (!racing && control in faceButtons) ||
        (racing && control == GamepadControl.LeftClick) || (layout == GamepadLayout.Xbox && control == GamepadControl.Dpad)
    val base =
        when {
            wheel || (ps5 && control == GamepadControl.Dpad) -> Color.Transparent
            control.isStick() || control == GamepadControl.Dpad -> skin.stickWell
            racing && control == GamepadControl.LeftClick -> skin.stickWell
            racing && control == GamepadControl.LeftTrigger -> Color(0xFF993E41)
            racing && control == GamepadControl.RightTrigger -> Color(0xFF267D54)
            ps5 && control in faceButtons -> Color(0xFF303641)
            shoulder -> skin.shoulder
            else -> skin.button
        }
    val pressed = input.pressed(output)
    val border =
        when {
            selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            base == Color.Transparent || racing -> null
            ps5 && control in faceButtons -> BorderStroke(1.dp, if (pressed) skin.accent else Color(0xFF626A76))
            ps5 && !control.isStick() -> null
            else -> BorderStroke(1.dp, if (pressed) skin.accent else skin.edge)
        }
    Surface(
        modifier,
        shape = if (ring) CircleShape else RoundedCornerShape(7.dp),
        color = base,
        border = border,
    ) {
        when {
            wheel -> RacingWheel(input.stick(output).x, skin.accent)
            control.isStick() -> ReferenceStick(
                input.stick(output),
                control == GamepadControl.LeftStick,
                skin,
                layout,
            )
            control == GamepadControl.Dpad -> ReferenceDpad(input.dpad, skin)
            else -> ReferenceButton(
                control = control,
                layout = layout,
                pressed = pressed,
                pressure = if (trigger) input.trigger(output) else 0f,
            )
        }
    }
}

@Composable
private fun ReferenceButton(
    control: GamepadControl,
    layout: GamepadLayout,
    pressed: Boolean,
    pressure: Float,
) {
    val color =
        when (layout) {
            GamepadLayout.Xbox -> xboxLetters[control]
            GamepadLayout.PlayStation -> playStationFaceColors[control]
            else -> null
        } ?: Color.White
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (pressed || pressure > 0f) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .fillMaxHeight(if (pressed) 1f else pressure)
                    .background(Color.White.copy(alpha = 0.24f)),
            )
        }
        if (layout == GamepadLayout.Xbox && (control == GamepadControl.View || control == GamepadControl.Menu)) {
            XboxCenterIcon(view = control == GamepadControl.View)
        } else {
            val label =
                if (layout == GamepadLayout.Racing && control == GamepadControl.Menu) {
                    "Ⅱ"
                } else {
                    control.displayLabel(layout)
                }
            val faceButton = layout != GamepadLayout.Racing && control in faceButtons
            val heightLimit = maxHeight.value * if (faceButton) 0.65f else 0.46f
            val widthLimit = maxWidth.value / (0.66f * label.length)
            Text(
                label,
                color = color,
                fontWeight = if (faceButton) FontWeight.Bold else FontWeight.Medium,
                fontSize = minOf(heightLimit, widthLimit, if (faceButton) 25f else 16f).sp,
                maxLines = 1,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

@Composable
private fun ReferenceStick(
    stick: GamepadStick,
    left: Boolean,
    skin: GamepadSkin,
    layout: GamepadLayout,
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val diameter = minOf(maxWidth, maxHeight)
        val cap = diameter * when {
            layout == GamepadLayout.Xbox -> 0.65f
            layout == GamepadLayout.PlayStation && !left -> 0.56f
            else -> 0.58f
        }
        Box(
            Modifier
                .offset(diameter * 0.16f * stick.x, diameter * 0.16f * stick.y)
                .size(cap)
                .background(skin.stickCap, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                val edge = 1.dp.toPx()
                val outline = if (layout == GamepadLayout.PlayStation) Color(0xFF89929E) else skin.edge
                drawCircle(outline, radius - edge / 2, style = Stroke(edge))
                if (layout == GamepadLayout.Xbox) {
                    drawCircle(skin.edge.copy(alpha = 0.55f), radius * 0.72f, style = Stroke(edge))
                }
            }
            Text(
                if (left) "LS" else "RS",
                color = Color.White,
                fontSize = (cap.value * 0.24f).coerceAtMost(16f).sp,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ReferenceDpad(direction: GamepadDirection, skin: GamepadSkin) {
    Canvas(Modifier.fillMaxSize()) {
        val half = size.minDimension * 0.44f
        val arm = half / 3f
        val cross =
            Path().apply {
                moveTo(center.x - arm, center.y - half)
                lineTo(center.x + arm, center.y - half)
                lineTo(center.x + arm, center.y - arm)
                lineTo(center.x + half, center.y - arm)
                lineTo(center.x + half, center.y + arm)
                lineTo(center.x + arm, center.y + arm)
                lineTo(center.x + arm, center.y + half)
                lineTo(center.x - arm, center.y + half)
                lineTo(center.x - arm, center.y + arm)
                lineTo(center.x - half, center.y + arm)
                lineTo(center.x - half, center.y - arm)
                lineTo(center.x - arm, center.y - arm)
                close()
            }
        drawPath(cross, skin.directionPad)
        drawPath(cross, skin.edge, style = Stroke(1.dp.toPx()))
        val arrow =
            Path().apply {
                moveTo(center.x, center.y - half * 0.89f)
                lineTo(center.x + arm * 0.54f, center.y - half * 0.58f)
                lineTo(center.x - arm * 0.54f, center.y - half * 0.58f)
                close()
            }
        for (index in 0 until 4) {
            val distance = abs(direction.ordinal - index * 2)
            val active = direction != GamepadDirection.Center && (distance <= 1 || distance == 7)
            rotate(index * 90f) {
                drawPath(arrow, if (active) skin.accent else Color(0xFFD0D5D9))
            }
        }
    }
}

@Composable
private fun RacingWheel(steering: Float, rim: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val radius = size.minDimension / 2f
        rotate(steering * 100f) {
            drawCircle(rim, radius * 0.87f, style = Stroke(radius * 0.23f))
            val spokeWidth = radius * 0.20f
            drawLine(rim, center + Offset(-0.79f, -0.33f) * radius, center, spokeWidth, StrokeCap.Round)
            drawLine(rim, center + Offset(0.79f, -0.33f) * radius, center, spokeWidth, StrokeCap.Round)
            drawLine(rim, center, center + Offset(0f, 0.88f) * radius, spokeWidth, StrokeCap.Round)
            drawCircle(Color(0xFF424B58), radius * 0.35f)
        }
    }
}

@Composable
private fun XboxCenterIcon(view: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val unit = minOf(size.width, size.height) / 24f
        if (view) {
            val rectangle = Size(unit * 10, unit * 7)
            drawRect(Color.White, center - Offset(7 * unit, 5 * unit), rectangle, style = Stroke(unit))
            drawRect(Color(0xFF343B43), center - Offset(4 * unit, 2 * unit), rectangle)
            drawRect(Color.White, center - Offset(4 * unit, 2 * unit), rectangle, style = Stroke(unit))
        } else {
            for (line in -1..1) {
                val y = center.y + line * 5 * unit
                drawLine(Color.White, Offset(center.x - 6 * unit, y), Offset(center.x + 6 * unit, y), 1.5f * unit)
            }
        }
    }
}
