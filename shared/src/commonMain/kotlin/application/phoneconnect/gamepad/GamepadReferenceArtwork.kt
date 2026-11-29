package application.phoneconnect.gamepad

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ControllerHome(
    skin: GamepadSkin,
    playStation: Boolean,
    pressed: Boolean,
    selected: Boolean,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val scale = size.minDimension / 28f
        val radius = size.minDimension / 2f - 1.dp.toPx()
        drawCircle(
            if (pressed) {
                skin.shoulder
            } else if (playStation) {
                skin.button
            } else {
                skin.stickWell
            },
            radius,
        )
        if (selected || !playStation) {
            drawCircle(
                if (selected) skin.accent else skin.edge,
                radius,
                style = Stroke(if (selected) 2.dp.toPx() else scale),
            )
        }
        drawHomeIcon(skin, playStation, pressed, scale)
    }
}

@Composable
internal fun PlayStationArtwork(
    board: DpSize,
    modifier: Modifier,
) {
    val scale = minOf(board.width / 360f, board.height / 195f)
    val touchpad = RoundedCornerShape(scale * 7f)
    val labelSize = (scale.value * 10f).sp
    Box(
        modifier
            .background(touchpadFill, touchpad)
            .border(1.dp, touchpadOutline, touchpad),
        contentAlignment = Alignment.Center,
    ) {
        Text("TOUCHPAD", color = touchpadLabel, fontSize = labelSize, maxLines = 1)
    }
    Canvas(Modifier.fillMaxSize()) {
        val width = scale.toPx() * 38f
        val height = scale.toPx() * 4f
        val indicatorCenter = size.height * (184f / 195f)
        drawRoundRect(
            touchpadIndicator,
            topLeft = Offset(center.x - width / 2f, indicatorCenter - height / 2f),
            size = Size(width, height),
            cornerRadius = CornerRadius(height / 2),
        )
    }
}

private fun DrawScope.drawHomeIcon(
    skin: GamepadSkin,
    playStation: Boolean,
    pressed: Boolean,
    scale: Float,
) {
    val icon = if (playStation && !pressed) Color(0xFFCDD4DE) else skin.accent
    val arm = 2f * scale
    val direction = center - Offset(4f * scale, 0f)
    val shell = Size(18f * scale, 10f * scale)
    val corner = CornerRadius(4f * scale)
    val outline = Stroke(1.25f * scale)
    val firstButton = center + Offset(4f * scale, -1.4f * scale)
    val secondButton = center + Offset(6f * scale, 1.4f * scale)
    drawRoundRect(
        color = icon,
        topLeft = center - Offset(shell.width / 2, shell.height / 2),
        size = shell,
        cornerRadius = corner,
        style = outline,
    )
    drawLine(icon, direction - Offset(arm, 0f), direction + Offset(arm, 0f), scale)
    drawLine(icon, direction - Offset(0f, arm), direction + Offset(0f, arm), scale)
    drawCircle(icon, scale, firstButton)
    drawCircle(icon, scale, secondButton)
}

private val touchpadFill = Color(0xFF252A33)
private val touchpadOutline = Color(0xFF555E6A)
private val touchpadLabel = Color(0xFFAAB2BF)
private val touchpadIndicator = Color(0xFF737C89)
