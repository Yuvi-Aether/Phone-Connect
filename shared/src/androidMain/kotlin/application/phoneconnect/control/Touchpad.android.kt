package application.phoneconnect.control

import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.motionEventSpy
import androidx.compose.ui.platform.LocalView

@Composable
@OptIn(ExperimentalComposeUiApi::class)
internal actual fun Modifier.unbufferedTouchInput(enabled: Boolean): Modifier {
    if (!enabled) return this
    val view = LocalView.current
    return motionEventSpy { event ->
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            // Remote pointer updates should not wait for the phone's next display frame.
            view.requestUnbufferedDispatch(event)
        }
    }
}
