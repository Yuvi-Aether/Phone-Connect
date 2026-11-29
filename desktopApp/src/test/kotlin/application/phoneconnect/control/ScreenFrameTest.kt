package application.phoneconnect.control

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class ScreenFrameTest {
    @Test
    fun slowDecodingFinishesSkipsWaitingFramesAndStopsWithTheViewer() =
        runBlocking {
            withTimeout(5000.milliseconds) {
                val clock = BroadcastFrameClock()
                val recomposer = Recomposer(coroutineContext + clock)
                val runner = launch(clock) { recomposer.runRecomposeAndApplyChanges() }
                val ticks =
                    launch {
                        while (isActive) {
                            Snapshot.sendApplyNotifications()
                            clock.sendFrame(System.nanoTime())
                            delay(1)
                        }
                    }
                val composition = Composition(FrameApplier(), recomposer)
                val frame = mutableStateOf<ByteArray?>(byteArrayOf(1))
                val started = Channel<Decode>(Channel.UNLIMITED)
                val applied = Channel<Int>(Channel.UNLIMITED)
                val rendered = Channel<ImageBitmap?>(Channel.UNLIMITED)
                try {
                    composition.setFrameContent(frame, started, applied, rendered)
                    val first = started.receive()
                    assertEquals(1, first.id)
                    for (id in 2..3) {
                        frame.value = byteArrayOf(id.toByte())
                        Snapshot.sendApplyNotifications()
                        applied.receiveAsFlow().first { it == id }
                    }
                    assertTrue(
                        started.tryReceive().isFailure,
                        "New frames must not restart an active decode",
                    )
                    val firstBitmap = ImageBitmap(1, 1)
                    first.result.complete(firstBitmap)
                    rendered.receiveAsFlow().first { it === firstBitmap }
                    val latest = started.receive()
                    assertEquals(3, latest.id, "Only the newest waiting frame should be decoded")
                    val latestBitmap = ImageBitmap(2, 1)
                    latest.result.complete(latestBitmap)
                    rendered.receiveAsFlow().first { it === latestBitmap }

                    frame.value = null
                    Snapshot.sendApplyNotifications()
                    applied.receiveAsFlow().first { it == 0 }
                    rendered.receiveAsFlow().first { it == null }

                    frame.value = byteArrayOf(4)
                    Snapshot.sendApplyNotifications()
                    val pending = started.receive()
                    composition.dispose()
                    pending.finished.await()
                    assertTrue(started.tryReceive().isFailure)
                } finally {
                    composition.dispose()
                    recomposer.close()
                    withContext(NonCancellable) {
                        ticks.cancelAndJoin()
                        runner.cancelAndJoin()
                    }
                }
            }
        }

    private fun Composition.setFrameContent(
        frame: State<ByteArray?>,
        started: Channel<Decode>,
        applied: Channel<Int>,
        rendered: Channel<ImageBitmap?>,
    ) {
        setContent {
            val input = frame.value
            val bitmap =
                screenFrame(input) { bytes ->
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
    }

    @Test
    fun decodingKeepsTheImageSizeLimitAndRejectsInvalidFrames() =
        runBlocking {
            fun png(
                width: Int,
                height: Int,
            ): ByteArray =
                ByteArrayOutputStream().use { bytes ->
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

    private class FrameApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun remove(
            index: Int,
            count: Int,
        ) = Unit

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = Unit

        override fun onClear() = Unit
    }

    private class Decode(
        val id: Int,
    ) {
        val result = CompletableDeferred<ImageBitmap>()
        val finished = CompletableDeferred<Unit>()
    }
}
