package application.phoneconnect.control

import kotlin.test.Test
import kotlin.test.assertEquals

class ScreenCaptureServiceTest {
    @Test
    fun rotationSwapsCaptureDimensionsWhileKeepingThePhoneAspectRatio() {
        assertEquals(432 to 960, ScreenCaptureService.captureSize(1080, 2400))
        assertEquals(960 to 432, ScreenCaptureService.captureSize(2400, 1080))
    }

    @Test
    fun smallerScreensAreNotUpscaledInEitherOrientation() {
        assertEquals(300 to 500, ScreenCaptureService.captureSize(300, 500))
        assertEquals(500 to 300, ScreenCaptureService.captureSize(500, 300))
    }
}
