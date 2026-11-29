package application.phoneconnect.control

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScreenFramePacerTest {
    private fun captures(
        refreshRate: Int,
        workNanos: Long,
    ): Int {
        val pacing = ScreenFramePacer()
        var count = 0
        repeat(refreshRate) { frame ->
            val now = frame * 1_000_000_000L / refreshRate
            if (pacing.shouldCapture(now)) {
                pacing.encoded(now, now + workNanos)
                count++
            }
        }
        return count
    }

    @Test
    fun fastDevicesReachTheCeilingWithoutRequiringA60HzDisplay() {
        assertTrue(captures(60, 5_000_000) in 59..60)
        assertTrue(captures(90, 5_000_000) in 59..60)
        assertTrue(captures(120, 5_000_000) in 59..60)
        assertTrue(captures(30, 5_000_000) in 29..30)
    }

    @Test
    fun expensiveEncodingAutomaticallyReducesFrameRate() {
        assertTrue(captures(120, 40_000_000) in 19..21)
    }

    @Test
    fun frameRateRecoversWhenThePhoneHasMoreProcessingHeadroom() {
        val pacing = ScreenFramePacer()
        var time = 0L
        repeat(8) {
            assertTrue(pacing.shouldCapture(time))
            pacing.encoded(time, time + 40_000_000)
            time += 50_000_000
        }
        var recoveredFrames = 0
        repeat(360) { tick ->
            val now = time + tick * 1_000_000_000L / 120
            if (pacing.shouldCapture(now)) {
                pacing.encoded(now, now + 5_000_000)
                if (tick >= 240) recoveredFrames++
            }
        }
        assertTrue(recoveredFrames in 59..60)
    }

    @Test
    fun resumingAfterIdleDoesNotBurstThroughMissedFrames() {
        val pacing = ScreenFramePacer()
        pacing.encoded(0, 5_000_000)
        assertTrue(pacing.shouldCapture(1_000_000_000))
        pacing.encoded(1_000_000_000, 1_005_000_000)
        assertFalse(pacing.shouldCapture(1_005_000_000))
        assertTrue(pacing.shouldCapture(1_017_000_000))
    }
}
