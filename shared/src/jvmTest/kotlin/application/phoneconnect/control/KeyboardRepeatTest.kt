package application.phoneconnect.control

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KeyboardRepeatTest {
    @Test
    fun aShortPressDoesNotStartAutomaticDeletion() = runBlocking {
        var repeats = 0
        val hold = launch(start = CoroutineStart.UNDISPATCHED) { repeatBackspace { repeats++ } }
        assertEquals(0, repeats)
        hold.cancelAndJoin()
        delay(450)
        assertEquals(0, repeats)
    }

    @Test
    fun holdingRepeatsAndReleaseOrDisposalCancelsFurtherDeletion() = runBlocking {
        val deletes = Channel<Unit>(Channel.UNLIMITED)
        val hold = launch { repeatBackspace { deletes.trySend(Unit) } }
        try {
            withTimeout(5000) { repeat(3) { deletes.receive() } }
        } finally {
            hold.cancelAndJoin()
        }
        while (deletes.tryReceive().isSuccess) {
        }
        assertNull(withTimeoutOrNull(160) { deletes.receive() })
    }
}
