package application.phoneconnect.control

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScreenFrameTest {
    @Test
    fun slowDecodingFinishesSkipsWaitingFramesAndStopsWithTheViewer() = runBlocking {
        withTimeout(5000) {
            val clock = BroadcastFrameClock()
            val recomposer = Recomposer(coroutineContext + clock)
            val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
            val ticks = launch {
                while (isActive) {
                    Snapshot.sendApplyNotifications()
                    clock.sendFrame(System.nanoTime())
                    delay(1)
                }
            }
            val composition = Composition(object : AbstractApplier<Unit>(Unit) {
                override fun insertTopDown(index: Int, instance: Unit) = Unit
                override fun insertBottomUp(index: Int, instance: Unit) = Unit
                override fun remove(index: Int, count: Int) = Unit
                override fun move(from: Int, to: Int, count: Int) = Unit
                override fun onClear() = Unit
            }, recomposer)
            val frame = mutableStateOf<ByteArray?>(byteArrayOf(1))
            val started = Channel<Decode>(Channel.UNLIMITED)
            val applied = Channel<Int>(Channel.UNLIMITED)
            val rendered = Channel<ImageBitmap?>(Channel.UNLIMITED)
            try {
                composition.setContent {
                    val input = frame.value
                    val bitmap = screenFrame(input) { bytes ->
                        val request = Decode(bytes[0].toInt())
                        started.send(request)
                        try {
                            request.result.await()
                        } finally {
                            request.finished.complete(Unit)
                        }
                    }
                    SideEffect {
                        applied.trySend(input?.first()?.toInt() ?: 0)
                        rendered.trySend(bitmap)
                    }
                }
                val first = started.receive()
                assertEquals(1, first.id)
                for (id in 2..3) {
                    frame.value = byteArrayOf(id.toByte())
                    Snapshot.sendApplyNotifications()
                    while (applied.receive() != id) {
                    }
                }
                assertTrue(
                    started.tryReceive().isFailure, "New frames must not restart an active decode"
                )
                val firstBitmap = ImageBitmap(1, 1)
                first.result.complete(firstBitmap)
                while (rendered.receive() !== firstBitmap) {
                }
                val latest = started.receive()
                assertEquals(3, latest.id, "Only the newest waiting frame should be decoded")
                val latestBitmap = ImageBitmap(2, 1)
                latest.result.complete(latestBitmap)
                while (rendered.receive() !== latestBitmap) {
                }

                frame.value = null
                Snapshot.sendApplyNotifications()
                while (applied.receive() != 0) {
                }
                while (rendered.receive() != null) {
                }

                frame.value = byteArrayOf(4)
                Snapshot.sendApplyNotifications()
                val pending = started.receive()
                composition.dispose()
                pending.finished.await()
                assertTrue(started.tryReceive().isFailure)
            } finally {
                composition.dispose()
                recomposer.close()
                ticks.cancelAndJoin()
                runner.cancelAndJoin()
            }
        }
    }

    @Test
    fun decodingKeepsTheImageSizeLimitAndRejectsInvalidFrames() = runBlocking {
        fun png(width: Int, height: Int): ByteArray = ByteArrayOutputStream().use { bytes ->
            ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", bytes)
            bytes.toByteArray()
        }
        assertNull(decodeScreenFrame(byteArrayOf(1, 2, 3)))
        assertNull(decodeScreenFrame(png(1921, 1)))
        assertNull(decodeScreenFrame(png(1, 1921)))
        val valid = checkNotNull(decodeScreenFrame(png(2, 3)))
        assertEquals(2, valid.width)
        assertEquals(3, valid.height)
    }

    private class Decode(val id: Int) {
        val result = CompletableDeferred<ImageBitmap>()
        val finished = CompletableDeferred<Unit>()
    }
}
