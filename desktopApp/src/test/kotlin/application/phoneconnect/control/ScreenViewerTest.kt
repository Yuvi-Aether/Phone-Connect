package application.phoneconnect.control

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.awt.Insets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenViewerTest {
    @Test
    fun cornersFollowThePhoneImageInPortraitLandscapeAndResizedWindows() {
        for (source in listOf(Size(432f, 960f), Size(960f, 432f))) {
            for (scale in listOf(ContentScale.Fit, ContentScale.FillBounds)) {
                val view = Size(800f, 600f)
                val outline = viewerScreenOutline(source, view, scale)
                val factor = scale.computeScaleFactor(source, view)
                assertEquals(source.width * factor.scaleX, outline.width, 0.001f)
                assertEquals(source.height * factor.scaleY, outline.height, 0.001f)
                assertEquals(view.width / 2, outline.left + outline.width / 2, 0.001f)
                assertEquals(view.height / 2, outline.top + outline.height / 2, 0.001f)
                assertTrue(outline.topLeftCornerRadius.x > 0)
                assertEquals(outline.topLeftCornerRadius, outline.bottomRightCornerRadius)
            }
        }
        val portrait = viewerScreenOutline(Size(432f, 960f), Size(800f, 600f), ContentScale.Fit)
        val landscape = viewerScreenOutline(Size(960f, 432f), Size(600f, 800f), ContentScale.Fit)
        assertEquals(portrait.topLeftCornerRadius, landscape.topLeftCornerRadius)
    }

    @Test
    fun roundedMaskClipsOnlyTheCornersAndKeepsTheCenterAndStraightEdges() {
        val outline = viewerScreenOutline(Size(100f, 200f), Size(300f, 200f), ContentScale.Fit)
        val image = ImageBitmap(300, 200)
        val canvas = Canvas(image)
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(outline) })
        canvas.drawRect(0f, 0f, 300f, 200f, Paint().apply { color = Color.Red })
        canvas.restore()
        val pixels = image.toPixelMap()
        assertEquals(0f, pixels[100, 0].alpha)
        assertEquals(0f, pixels[199, 199].alpha)
        assertEquals(0f, pixels[99, 100].alpha)
        assertEquals(Color.Red, pixels[150, 100])
        assertEquals(Color.Red, pixels[150, 0])
        assertEquals(Color.Red, pixels[100, 100])
    }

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

    @Test
    fun automaticSizingFillsRoundedPixelDimensionsWithoutBlackStrips() {
        val insets = Insets(30, 8, 8, 8)
        listOf(432 to 960, 960 to 432).forEach { (width, height) ->
            val size = viewerSize(width, height, 700, 600, insets)
            val fittedSize = DpSize(size.width.dp, size.height.dp)
            val contentWidth = (size.width - insets.left - insets.right).toFloat()
            val contentHeight = (size.height - insets.top - insets.bottom).toFloat()
            val scale =
                viewerContentScale(fittedSize, fittedSize).computeScaleFactor(
                    Size(width.toFloat(), height.toFloat()),
                    Size(contentWidth, contentHeight),
                )
            assertEquals(contentWidth, width * scale.scaleX, 0.001f)
            assertEquals(contentHeight, height * scale.scaleY, 0.001f)
        }
    }

    @Test
    fun manuallyResizingTheWindowKeepsTheWholePhoneInProportion() {
        val scale =
            viewerContentScale(DpSize(800.dp, 600.dp), DpSize(432.dp, 960.dp)).computeScaleFactor(
                Size(432f, 960f),
                Size(800f, 600f),
            )
        assertEquals(scale.scaleX, scale.scaleY)
        assertTrue(432 * scale.scaleX <= 800 && 960 * scale.scaleY <= 600)
    }
}
