package application.phoneconnect.gamepad

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import application.phoneconnect.control.unbufferedTouchInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TOUCHPAD_TAP_LIMIT_MILLIS = 250L
private const val TOUCHPAD_PRESS_MILLIS = 80L
private const val TOUCHPAD_RELEASE_MILLIS = 16L
private const val TOUCHPAD_TRAVEL = 0.45f

@Composable
internal fun playTouchpad(
    onMove: (GamepadStick?) -> Unit,
    onPress: (Boolean) -> Unit,
): Modifier {
    val move by rememberUpdatedState(onMove)
    val press by rememberUpdatedState(onPress)
    val scope = rememberCoroutineScope()
    val tapLock = remember { Mutex() }

    fun tap(): Boolean {
        scope.launch {
            tapLock.withLock {
                press(true)
                try {
                    delay(TOUCHPAD_PRESS_MILLIS)
                } finally {
                    press(false)
                }
                delay(TOUCHPAD_RELEASE_MILLIS)
            }
        }
        return true
    }

    return Modifier
        .unbufferedTouchInput(true)
        .semantics {
            contentDescription = "Touchpad"
            role = Role.Button
            onClick("Press View", action = ::tap)
        }.pointerInput(Unit) {
            awaitEachGesture {
                playTouchpadGesture({ move(it) }, ::tap)
            }
        }
}

private suspend fun AwaitPointerEventScope.playTouchpadGesture(
    move: (GamepadStick?) -> Unit,
    tap: () -> Boolean,
) {
    val down = awaitFirstDown()
    down.consume()
    val travel = (size.height * TOUCHPAD_TRAVEL).coerceAtLeast(1f)
    var dragging = false
    var tapped = false
    try {
        var pressed: Boolean
        do {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }?.takeUnless { it.isConsumed }
            pressed = change?.pressed == true
            if (change != null) {
                val delta = change.position - down.position
                if (delta.getDistance() > viewConfiguration.touchSlop) dragging = true
                change.consume()
                if (!pressed) {
                    tapped = !dragging && change.uptimeMillis - down.uptimeMillis <= TOUCHPAD_TAP_LIMIT_MILLIS
                } else if (dragging) {
                    move(GamepadStick(delta.x / travel, delta.y / travel))
                }
            }
        } while (pressed)
    } finally {
        if (dragging) move(null)
    }
    if (tapped) tap()
}
