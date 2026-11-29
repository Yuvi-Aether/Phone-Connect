package application.phoneconnect.control

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchpadTest {
    @Test
    fun fractionalPointerMovementAccumulatesAcrossEvents() {
        val sent = mutableListOf<RemoteInput>()
        val gesture = TouchpadGesture(point(1, time = 100), TapHistory(), { false }, sent::add, 8f, 40, 300)
        gesture.update(PointerEvent(listOf(point(1, Offset(0.4f, 0f)))))
        gesture.update(PointerEvent(listOf(point(1, Offset(0.8f, 0f), Offset(0.4f, 0f)))))
        gesture.update(PointerEvent(listOf(point(1, Offset(1.2f, 0f), Offset(0.8f, 0f)))))
        gesture.release()

        assertEquals(listOf(RemoteInput(InputKind.Move, 1, 0)), sent)
    }

    @Test
    fun secondFingerReleasesAutomaticDragAndKeepsScrollCalibration() {
        val sent = mutableListOf<RemoteInput>()
        val taps = TapHistory().apply { end(100, Offset.Zero, true) }
        val gesture = TouchpadGesture(point(1, time = 180), taps, { false }, sent::add, 8f, 40, 300)
        gesture.update(PointerEvent(listOf(point(1), point(2))))
        gesture.update(PointerEvent(listOf(point(1, Offset(0f, 40f)), point(2, Offset(0f, 40f)))))
        gesture.update(PointerEvent(listOf(point(1, pressed = false), point(2, pressed = false))))
        gesture.finish()
        gesture.release()

        assertEquals(
            listOf(
                RemoteInput(InputKind.DragStart),
                RemoteInput(InputKind.DragEnd),
                RemoteInput(InputKind.Scroll, y = 1),
            ),
            sent,
        )
    }

    private fun point(
        id: Long,
        position: Offset = Offset.Zero,
        previous: Offset = Offset.Zero,
        pressed: Boolean = true,
        time: Long = 200,
    ): PointerInputChange =
        PointerInputChange(
            id = PointerId(id),
            uptimeMillis = time,
            position = position,
            pressed = pressed,
            previousUptimeMillis = time - 1,
            previousPosition = previous,
            previousPressed = true,
            isInitiallyConsumed = false,
        )

    @Test
    fun secondNearbyTapStartsSelectionAndCancelledGesturesDoNotCarryOver() {
        val taps = TapHistory()
        assertFalse(taps.start(100, Offset.Zero, 40, 300, 32f))
        taps.end(150, Offset.Zero, true)
        assertTrue(taps.start(220, Offset(4f, 5f), 40, 300, 32f))
        taps.end(600, Offset(40f, 50f), false)
        assertFalse(taps.start(700, Offset(40f, 50f), 40, 300, 32f))
    }

    @Test
    fun separateOrSlowTapsDoNotHoldTheMouseButton() {
        val taps = TapHistory()
        taps.end(100, Offset.Zero, true)
        assertFalse(taps.start(200, Offset(100f, 100f), 40, 300, 32f))
        taps.end(250, Offset.Zero, true)
        assertFalse(taps.start(600, Offset.Zero, 40, 300, 32f))
        taps.end(650, Offset.Zero, true)
        assertFalse(taps.start(660, Offset.Zero, 40, 300, 32f))
    }
}
