package application.phoneconnect.gamepad

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GamepadDatagramsTest {
    @Test
    fun rejectsTamperedExpiredAndReplayedReportsWithoutAdvancingTheSequence() {
        val key = ByteArray(GAMEPAD_KEY_BYTES) { it.toByte() }
        val sender = GamepadDatagrams(key)
        val receiver = GamepadDatagrams(key)
        val report = GamepadState(buttons = GamepadControl.View.buttonBit, leftTrigger = 0.65f).toXboxReport()
        val first = sender.encode(1, 2, report)
        val second = sender.encode(2, 6, report)
        val damaged = second.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertNull(receiver.decode(first, first.size - 1))
        assertNull(receiver.decode(damaged, damaged.size))
        assertNull(GamepadDatagrams(ByteArray(GAMEPAD_KEY_BYTES)).decode(second, second.size))
        assertContentEquals(report, receiver.decode(second, second.size))
        assertNull(receiver.decode(first, first.size))
        assertNull(receiver.decode(second, second.size))
        val stale = sender.encode(3, 5, report)
        assertNull(receiver.decode(stale, stale.size))
        val fresh = sender.encode(4, 7, report)
        assertContentEquals(report, receiver.decode(fresh, fresh.size))
    }

    @Test
    fun aTapBetweenSnapshotsSurvivesAndSuspendingReleasesIt() {
        val neutral = GamepadState().toXboxReport()
        val tap =
            GamepadState(
                buttons = GamepadControl.A.buttonBit,
                dpad = GamepadDirection.DownRight,
                rightTrigger = 1f,
            )
        val digitalTap = tap.copy(rightTrigger = 0f).toXboxReport()
        val snapshots = GamepadSnapshots()
        snapshots.update(tap.toXboxReport(), suspendInput = false, now = 0)
        snapshots.update(neutral, suspendInput = false, now = 1)
        val period = NANOS_PER_SECOND / 250
        repeat(6) { frame ->
            assertContentEquals(digitalTap, snapshots.take(period * frame + 2).first)
        }
        assertContentEquals(neutral, snapshots.take(period * 6 + 2).first)

        snapshots.update(tap.toXboxReport(), suspendInput = false, now = period * 10)
        snapshots.update(neutral, suspendInput = true, now = period * 11)
        val (report, suspended) = snapshots.take(period * 12)
        assertEquals(true, suspended)
        assertContentEquals(neutral, assertNotNull(report))
        assertNull(snapshots.take(period * 12 + NANOS_PER_SECOND).first)
    }
}
