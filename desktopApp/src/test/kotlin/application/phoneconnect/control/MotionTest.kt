package application.phoneconnect.control

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionTest {
    @Test
    fun aBurstBecomesEvenStepsAndFinishesWithoutOvershooting() {
        val motion = Motion()
        repeat(4) { motion.add(6, -3, 0) }
        assertEquals(8 to -4, motion.step(8_000_000))
        assertEquals(8 to -4, motion.step(16_000_000))
        assertEquals(8 to -4, motion.step(24_000_000))
        assertFalse(motion.pending)
        assertEquals(0 to 0, motion.step(32_000_000))
    }

    @Test
    fun smallAndChangingMovementsKeepTheirExactTotalsAndFlushBeforeClicks() {
        val motion = Motion()
        motion.add(1, -1, 0)
        val first = motion.step(8_000_000)
        motion.add(-5, 8, 9_000_000)
        val second = motion.step(16_000_000)
        val remainder = motion.flush()
        assertEquals(-4, first.first + second.first + remainder.first)
        assertEquals(7, first.second + second.second + remainder.second)
        assertFalse(motion.pending)
        motion.add(100, 100, 40_000_000)
        motion.clear()
        assertEquals(0 to 0, motion.step(48_000_000))
        assertFalse(motion.pending)
    }

    @Test
    fun windowsPointerTimerTicksAndReleasesItsHandle() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val started = System.nanoTime()
        MotionTimer().use { timer -> repeat(3) { timer.tick() } }
        assertTrue(System.nanoTime() - started >= 16_000_000)
    }
}
