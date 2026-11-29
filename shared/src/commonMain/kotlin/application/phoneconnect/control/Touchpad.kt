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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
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
                    val gesture =
                        TouchpadGesture(
                            first,
                            taps,
                            { holdingLeft },
                            onInput,
                            viewConfiguration.touchSlop,
                            viewConfiguration.doubleTapMinTimeMillis,
                            viewConfiguration.doubleTapTimeoutMillis,
                        )
                    try {
                        trackTouchpadGesture(gesture)
                        gesture.finish()
                    } finally {
                        gesture.release()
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

private suspend fun AwaitPointerEventScope.trackTouchpadGesture(gesture: TouchpadGesture) {
    do {
        val event = awaitPointerEvent()
        gesture.update(event)
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}

internal class TouchpadGesture(
    private val first: PointerInputChange,
    private val taps: TapHistory,
    private val holdingLeft: () -> Boolean,
    private val onInput: (RemoteInput) -> Unit,
    private val touchSlop: Float,
    doubleTapMinimum: Long,
    doubleTapTimeout: Long,
) {
    private var automaticDrag =
        taps.start(
            first.uptimeMillis,
            first.position,
            doubleTapMinimum,
            doubleTapTimeout,
            touchSlop * DOUBLE_TAP_SLOP_MULTIPLIER,
        ) && !holdingLeft()
    private var travelled = 0f
    private var multiTouch = false
    private var remainderX = 0f
    private var remainderY = 0f
    private var ended = first.uptimeMillis

    init {
        if (automaticDrag) onInput(RemoteInput(InputKind.DragStart))
    }

    fun update(event: PointerEvent) {
        ended = event.changes.firstOrNull()?.uptimeMillis ?: ended
        multiTouch = multiTouch || event.changes.count { it.pressed } > 1
        if (multiTouch && automaticDrag) {
            release()
            automaticDrag = false
        }
        move(event.changes.filter { it.pressed && it.previousPressed })
    }

    private fun move(fingers: List<PointerInputChange>) {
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
                remainderX += dx / SCROLL_PIXELS_PER_STEP
                remainderY += dy / SCROLL_PIXELS_PER_STEP
                val x = remainderX.toInt().coerceIn(-MAX_SCROLL_DELTA, MAX_SCROLL_DELTA)
                val y = remainderY.toInt().coerceIn(-MAX_SCROLL_DELTA, MAX_SCROLL_DELTA)
                if (x != 0 || y != 0) {
                    onInput(RemoteInput(InputKind.Scroll, x, y))
                    remainderX -= x
                    remainderY -= y
                }
            } else {
                remainderX += dx
                remainderY += dy
                val x = remainderX.roundToInt().coerceIn(-MAX_POINTER_DELTA, MAX_POINTER_DELTA)
                val y = remainderY.roundToInt().coerceIn(-MAX_POINTER_DELTA, MAX_POINTER_DELTA)
                if (x != 0 || y != 0) {
                    onInput(RemoteInput(InputKind.Move, x, y))
                    remainderX -= x
                    remainderY -= y
                }
            }
        }
    }

    fun finish() {
        val tap = !multiTouch && travelled < touchSlop && ended - first.uptimeMillis < TAP_TIMEOUT_MILLIS
        val click = tap && !automaticDrag && !holdingLeft()
        if (click) onInput(RemoteInput(InputKind.Click, MouseButton.Left.ordinal))
        taps.end(ended, first.position, click)
    }

    fun release() {
        if (automaticDrag && !holdingLeft()) onInput(RemoteInput(InputKind.DragEnd))
    }
}

private const val DOUBLE_TAP_SLOP_MULTIPLIER = 4
private const val SCROLL_PIXELS_PER_STEP = 35
private const val TAP_TIMEOUT_MILLIS = 350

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
