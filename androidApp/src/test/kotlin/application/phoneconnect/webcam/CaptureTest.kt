package application.phoneconnect.webcam

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CaptureTest {
    @Test
    fun keepsRotationWhileScreenIsOffAndResumesWhenItWakes() {
        val rotation = CameraRotation(initialRotation = 1)
        assertEquals(1, rotation.update(0, isInteractive = false))
        assertEquals(3, rotation.update(3, isInteractive = true))
        assertEquals(3, rotation.update(0, isInteractive = false))
        assertEquals(3, rotation.update(2, isInteractive = false))
        assertEquals(2, rotation.update(2, isInteractive = true))
        assertEquals(0, rotation.update(0, isInteractive = true))
        assertEquals(0, rotation.update(1, isInteractive = false))
        assertEquals(1, rotation.update(1, isInteractive = true))
    }

    @Test
    fun mirrorsUprightVideoAndKeepsChromaPairsTogether() {
        val frame = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 21, 11, 22, 12)
        val mirrored = frame.copyOf()
        mirrorNv21(mirrored, 4, 2)
        assertContentEquals(byteArrayOf(4, 3, 2, 1, 8, 7, 6, 5, 22, 12, 21, 11), mirrored)
        mirrorNv21(mirrored, 4, 2)
        assertContentEquals(frame, mirrored)
        val portrait = rotateNv21(frame, 4, 2, 90)
        mirrorNv21(portrait, 2, 4)
        assertContentEquals(byteArrayOf(1, 5, 2, 6, 3, 7, 4, 8, 21, 11, 22, 12), portrait)
        assertFailsWith<IllegalArgumentException> { mirrorNv21(ByteArray(8), 4, 2) }
    }

    @Test
    fun automaticallyChoosesTheCompatibleCameraRate() {
        assertEquals(60, automaticFrameRate(listOf(15..30, 30..60), 16_666_667))
        assertEquals(30, automaticFrameRate(listOf(30..60), 33_333_333))
        assertEquals(30, automaticFrameRate(listOf(15..30), 16_666_667))
        assertEquals(30, automaticFrameRate(listOf(30..120), 8_333_333))
        assertEquals(30, automaticFrameRate(emptyList(), 0))
    }

    @Test
    fun rotatesLumaAndChromaWithoutASecondJpegEncode() {
        val frame = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 21, 11, 22, 12)
        assertContentEquals(
            byteArrayOf(5, 1, 6, 2, 7, 3, 8, 4, 21, 11, 22, 12),
            rotateNv21(frame, 4, 2, 90),
        )
        assertContentEquals(
            byteArrayOf(8, 7, 6, 5, 4, 3, 2, 1, 22, 12, 21, 11),
            rotateNv21(frame, 4, 2, 180),
        )
        assertContentEquals(
            byteArrayOf(4, 8, 3, 7, 2, 6, 1, 5, 22, 12, 21, 11),
            rotateNv21(frame, 4, 2, 270),
        )
        assertContentEquals(frame, rotateNv21(rotateNv21(frame, 4, 2, 90), 2, 4, 270))
    }

    @Test
    fun rejectsUnsupportedRotationAndWrongBufferSize() {
        assertFailsWith<IllegalArgumentException> { rotateNv21(ByteArray(12), 4, 2, 45) }
        assertFailsWith<IllegalArgumentException> { rotateNv21(ByteArray(8), 4, 2, 90) }
    }

    @Test
    fun packsPaddedLumaAndInterleavedChroma() {
        val y = ByteBuffer.wrap(byteArrayOf(9, 1, 2, 3, 4, 0, 0, 5, 6, 7, 8)).apply { position(1) }
        val u = ByteBuffer.wrap(byteArrayOf(11, 21, 12))
        val v = ByteBuffer.wrap(byteArrayOf(21, 11, 22))
        assertContentEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 21, 11, 22, 12),
            packNv21(4, 2, listOf(y, u, v), intArrayOf(6, 4, 4), intArrayOf(1, 2, 2)),
        )
    }

    @Test
    fun packsStridedLumaAndPlanarChromaWithoutMovingBufferPositions() {
        val y =
            ByteBuffer
                .wrap(byteArrayOf(99, 1, 0, 2, 0, 3, 0, 4, 0, 0, 0, 5, 0, 6, 0, 7, 0, 8))
                .apply { position(1) }
        val u = ByteBuffer.wrap(byteArrayOf(99, 11, 12)).apply { position(1) }
        val v = ByteBuffer.wrap(byteArrayOf(99, 21, 22)).apply { position(1) }
        assertContentEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 21, 11, 22, 12),
            packNv21(4, 2, listOf(y, u, v), intArrayOf(10, 2, 2), intArrayOf(2, 1, 1)),
        )
        assertEquals(listOf(1, 1, 1), listOf(y.position(), u.position(), v.position()))
    }

    @Test
    fun rejectsOddDimensionsAndTruncatedPlanes() {
        assertFailsWith<IllegalArgumentException> {
            packNv21(
                3,
                2,
                emptyList(),
                intArrayOf(),
                intArrayOf(),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            packNv21(
                4,
                2,
                List(3) { ByteBuffer.allocate(1) },
                intArrayOf(4, 2, 2),
                intArrayOf(1, 1, 1),
            )
        }
    }
}
