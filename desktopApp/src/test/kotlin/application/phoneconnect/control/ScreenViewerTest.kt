package application.phoneconnect.control

import java.awt.Insets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenViewerTest {
    @Test
    fun portraitAndLandscapeFitTheMonitorWithTheirCapturedAspectRatio() {
        listOf(432 to 960, 960 to 432).forEach { (width, height) ->
            val size = viewerSize(width, height, 700, 600, Insets(30, 8, 8, 8))
            assertTrue(size.width <= 700 && size.height <= 600)
            val contentWidth = size.width - 16
            val contentHeight = size.height - 38
            assertEquals(width.toDouble() / height, contentWidth.toDouble() / contentHeight, 0.005)
        }
    }

    @Test
    fun smallFramesKeepTheirNaturalSize() {
        val size = viewerSize(200, 400, 1000, 1000, Insets(30, 8, 8, 8))
        assertEquals(216, size.width)
        assertEquals(438, size.height)
    }
}
