package application.phoneconnect.control

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun Touchpad(
    enabled: Boolean,
    dragging: Boolean,
    send: (RemoteInput) -> Unit,
    modifier: Modifier = Modifier,
) {
    val onInput by rememberUpdatedState(send)
    val holdingLeft by rememberUpdatedState(dragging)
    Box(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .semantics {
                contentDescription =
                    "Touchpad. Move one finger, tap to click, or use two fingers to scroll."
            }.unbufferedTouchInput(enabled)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val taps = TapHistory()
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    val started = first.uptimeMillis
                    var automaticDrag =
                        taps.start(
                            started,
                            first.position,
                            viewConfiguration.doubleTapMinTimeMillis,
                            viewConfiguration.doubleTapTimeoutMillis,
                            viewConfiguration.touchSlop * 4,
                        ) && !holdingLeft
                    if (automaticDrag) onInput(RemoteInput(InputKind.DragStart))
                    var travelled = 0f
                    var multiTouch = false
                    var remainderX = 0f
                    var remainderY = 0f
                    var ended = started
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val fingers = event.changes.filter { it.pressed && it.previousPressed }
                            ended = event.changes.firstOrNull()?.uptimeMillis ?: ended
                            multiTouch = multiTouch || event.changes.count { it.pressed } > 1
                            if (multiTouch && automaticDrag) {
                                if (!holdingLeft) onInput(RemoteInput(InputKind.DragEnd))
                                automaticDrag = false
                            }
                            if (fingers.isNotEmpty()) {
                                val dx =
                                    fingers
                                        .map { it.position.x - it.previousPosition.x }
                                        .average()
                                        .toFloat()
                                val dy =
                                    fingers
                                        .map { it.position.y - it.previousPosition.y }
                                        .average()
                                        .toFloat()
                                travelled += kotlin.math.abs(dx) + kotlin.math.abs(dy)
                                if (fingers.size > 1) {
                                    remainderX += dx / 35
                                    remainderY += dy / 35
                                    val x = remainderX.toInt().coerceIn(-20, 20)
                                    val y = remainderY.toInt().coerceIn(-20, 20)
                                    if (x != 0 || y != 0) {
                                        onInput(RemoteInput(InputKind.Scroll, x, y))
                                        remainderX -= x
                                        remainderY -= y
                                    }
                                } else {
                                    remainderX += dx
                                    remainderY += dy
                                    val x = remainderX.roundToInt().coerceIn(-2048, 2048)
                                    val y = remainderY.roundToInt().coerceIn(-2048, 2048)
                                    if (x != 0 || y != 0) {
                                        onInput(RemoteInput(InputKind.Move, x, y))
                                        remainderX -= x
                                        remainderY -= y
                                    }
                                }
                            }
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        val tap =
                            !multiTouch && travelled < viewConfiguration.touchSlop && ended - started < 350
                        if (tap && !automaticDrag && !holdingLeft) {
                            onInput(RemoteInput(InputKind.Click, MouseButton.Left.ordinal))
                        }
                        taps.end(ended, first.position, tap && !automaticDrag && !holdingLeft)
                    } finally {
                        if (automaticDrag && !holdingLeft) onInput(RemoteInput(InputKind.DragEnd))
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Text(
            "Move · Tap to click · Two fingers to scroll\nHold Left or double-tap and hold to select or drag",
            Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
internal expect fun Modifier.unbufferedTouchInput(enabled: Boolean): Modifier

internal class TapHistory {
    private var previous: Pair<Long, Offset>? = null

    fun start(
        time: Long,
        position: Offset,
        minimum: Long,
        timeout: Long,
        distance: Float,
    ): Boolean {
        val tap = previous
        previous = null
        return tap != null && time - tap.first in minimum..timeout && (position - tap.second).getDistance() <= distance
    }

    fun end(
        time: Long,
        position: Offset,
        wasTap: Boolean,
    ) {
        previous = if (wasTap) time to position else null
    }
}
