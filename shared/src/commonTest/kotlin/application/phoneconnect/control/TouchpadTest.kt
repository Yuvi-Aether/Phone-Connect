package application.phoneconnect.control

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TouchpadTest {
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
