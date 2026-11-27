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
        drawCircle(if (pressed) skin.shoulder else if (playStation) skin.button else skin.stickWell, radius)
        if (selected || !playStation) {
            drawCircle(if (selected) skin.accent else skin.edge, radius, style = Stroke(if (selected) 2.dp.toPx() else scale))
        }
        val icon = if (playStation && !pressed) Color(0xFFCDD4DE) else skin.accent
        val arm = 2f * scale
        val direction = center - Offset(4f * scale, 0f)
        drawRoundRect(
            color = icon,
            topLeft = center - Offset(9f * scale, 5f * scale),
            size = Size(18f * scale, 10f * scale),
            cornerRadius = CornerRadius(4f * scale),
            style = Stroke(1.25f * scale),
        )
        drawLine(icon, direction - Offset(arm, 0f), direction + Offset(arm, 0f), scale)
        drawLine(icon, direction - Offset(0f, arm), direction + Offset(0f, arm), scale)
        drawCircle(icon, scale, center + Offset(4f * scale, -1.4f * scale))
        drawCircle(icon, scale, center + Offset(6f * scale, 1.4f * scale))
    }
}

@Composable
internal fun PlayStationArtwork(board: DpSize, modifier: Modifier) {
    val scale = minOf(board.width / 360f, board.height / 195f)
    val touchpad = RoundedCornerShape(scale * 7f)
    Box(
        modifier
            .background(Color(0xFF252A33), touchpad)
            .border(1.dp, Color(0xFF555E6A), touchpad),
        contentAlignment = Alignment.Center,
    ) {
        Text("TOUCHPAD", color = Color(0xFFAAB2BF), fontSize = (scale.value * 10f).sp, maxLines = 1)
    }
    Canvas(Modifier.fillMaxSize()) {
        val width = scale.toPx() * 38f
        val height = scale.toPx() * 4f
        drawRoundRect(
            Color(0xFF737C89),
            topLeft = Offset(center.x - width / 2f, size.height * (184f / 195f) - height / 2f),
            size = Size(width, height),
            cornerRadius = CornerRadius(height / 2),
        )
    }
}


