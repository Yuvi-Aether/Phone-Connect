package application.phoneconnect.control

import application.phoneconnect.model.AppState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RemoteSessionsTest {
    private val phone = DeviceIdentity("00000000-0000-0000-0000-000000000001", "Phone", DevicePlatform.Android)
    private val state = AppState(phone, remotePeers = setOf("pc"), webcamPeers = setOf("pc"))

    @Test
    fun manualCaptureRequiresTheFeatureCapabilityAndNoExistingSession() {
        assertTrue(state.canStartCapture("pc", RemoteFeature.Screen, null))
        assertTrue(state.canStartCapture("pc", RemoteFeature.Webcam, null))
        assertFalse(state.copy(remotePeers = emptySet()).canStartCapture("pc", RemoteFeature.Screen, null))
        assertFalse(state.copy(webcamPeers = emptySet()).canStartCapture("pc", RemoteFeature.Webcam, null))
        assertFalse(state.canStartCapture("other pc", RemoteFeature.Screen, null))
        assertFalse(state.canStartCapture("pc", RemoteFeature.Control, null))
        assertFalse(state.canStartCapture("pc", RemoteFeature.GameMode, null))
    }

    @Test
    fun consentMustMatchTheExactRequestAndAwaitingPhase() {
        for (feature in listOf(RemoteFeature.Screen, RemoteFeature.Webcam)) {
            assertFalse(state.canStartCapture("pc", feature, "expired request"))
            for (phase in RemotePhase.entries) {
                val pending = RemoteSessionState("pc", feature, "request", phase)
                val current = state.copy(remoteSessions = listOf(pending))
                assertEquals(phase == RemotePhase.AwaitingConsent, current.canStartCapture("pc", feature, "request"))
                assertFalse(current.canStartCapture("pc", feature, null))
                assertFalse(current.canStartCapture("pc", feature, "different request"))
                assertFalse(current.canStartCapture("other pc", feature, "request"))
            }
        }
    }

    @Test
    fun activeSessionChecksIncludeThePeerFeatureIdAndPhase() {
        for (phase in RemotePhase.entries) {
            val session = RemoteSessionState("pc", RemoteFeature.Screen, "session", phase)
            val current = state.copy(remoteSessions = listOf(session))
            assertEquals(session, current.remoteSession("pc", RemoteFeature.Screen))
            assertEquals(
                phase == RemotePhase.Active,
                current.isRemoteSessionActive("pc", RemoteFeature.Screen, "session"),
            )
            assertFalse(current.isRemoteSessionActive("other pc", RemoteFeature.Screen, "session"))
            assertFalse(current.isRemoteSessionActive("pc", RemoteFeature.Webcam, "session"))
            assertFalse(current.isRemoteSessionActive("pc", RemoteFeature.Screen, "old session"))
            assertFalse(current.isRemoteSessionActive("pc", RemoteFeature.Screen, null))
        }
    }
}
