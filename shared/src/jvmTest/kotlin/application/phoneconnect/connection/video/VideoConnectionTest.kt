package application.phoneconnect.connection.video

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.awaitNoRemoteSessions
import application.phoneconnect.connection.awaitRemotePhase
import application.phoneconnect.connection.onlyRemoteSession
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VideoConnectionTest {
    @Test
    fun olderPcKeepsControlWithoutOfferingWebcam() {
        ConnectionFixture(pcWebcam = false).use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            assertTrue(
                devices.phone.state.value.webcamPeers
                    .isEmpty(),
            )
            devices.phone.startWebcam(pc)
            assertTrue(
                devices.phone.state.value.remoteSessions
                    .isEmpty(),
            )
            devices.requestConsent(RemoteFeature.Control)
        }
    }

    @Test
    fun changingWebcamLensAndMirrorKeepsTheAuthorizedSession() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            devices.phone.startWebcam(pc)
            devices.pc.awaitRemotePhase(RemotePhase.Active)
            val id =
                devices.phone.onlyRemoteSession.id
            repeat(3) {
                devices.phone.setWebcamCamera(false)
                assertTrue(devices.phone.state.value.webcamSwitchingCamera)
                devices.phone.webcamCameraReady(true, 60)
                assertTrue(
                    devices.phone.state.value.webcamSwitchingCamera,
                    "A stale camera callback must not finish a switch",
                )
                devices.phone.webcamCameraReady(false, 30)
                assertFalse(devices.phone.state.value.webcamSwitchingCamera)
                devices.phone.setWebcamMirrored(true)
                devices.phone.sendWebcamFrame(pc, byteArrayOf(42), id)
                awaitCondition {
                    devices.pc.state.value.webcamFrames[phone]
                        ?.contentEquals(byteArrayOf(42)) == true
                }
                devices.phone.setWebcamCamera(true)
                devices.phone.webcamCameraReady(true, 60)
                devices.phone.setWebcamMirrored(false)
                assertEquals(
                    id,
                    devices.phone.onlyRemoteSession.id,
                )
                assertEquals(
                    id,
                    devices.pc.onlyRemoteSession.id,
                )
            }
        }
    }

    @Test
    fun webcamNeedsConsentAndStopsOnDisconnect() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            awaitCondition { pc in devices.phone.state.value.webcamPeers }
            devices.pc.requestRemote(phone, RemoteFeature.Webcam)
            devices.phone.awaitRemotePhase(RemotePhase.AwaitingConsent)
            devices.phone.sendWebcamFrame(
                pc,
                byteArrayOf(1),
                devices.phone.onlyRemoteSession.id,
            )
            assertTrue(
                devices.pc.state.value.webcamFrames
                    .isEmpty(),
            )
            devices.phone.startWebcam(pc)
            devices.pc.awaitRemotePhase(RemotePhase.Active)
            devices.phone.sendWebcamFrame(
                pc,
                byteArrayOf(4, 5, 6),
                devices.phone.onlyRemoteSession.id,
            )
            awaitCondition {
                devices.pc.state.value.webcamFrames[phone]?.contentEquals(
                    byteArrayOf(
                        4,
                        5,
                        6,
                    ),
                ) == true
            }
            devices.pc.stopRemote(phone, RemoteFeature.Webcam)
            devices.phone.awaitNoRemoteSessions()
            assertTrue(
                devices.pc.state.value.webcamFrames
                    .isEmpty(),
            )
            devices.phone.startWebcam(pc)
            devices.pc.awaitRemotePhase(RemotePhase.Active)
            devices.phone.disconnect(pc)
            devices.pc.awaitNoRemoteSessions()
            assertTrue(
                devices.pc.state.value.webcamFrames
                    .isEmpty(),
            )
        }
    }

    @Test
    fun onlyOnePhoneCanOwnTheWindowsWebcam() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            devices.phone.startWebcam(pc)
            devices.pc.awaitRemotePhase(RemotePhase.Active)
            val store =
                InstallationStore(
                    File(devices.directory, "second-camera"),
                    DevicePlatform.Android,
                    "Second camera",
                )
            val second = Controller(store)
            try {
                second.scanPairingCode(devices.invitation().encode())
                second.confirmScannedDevice()
                awaitCondition {
                    devices.pc.state.value.incomingDevice
                        ?.id == store.id
                }
                devices.pc.approveIncomingDevice(true)
                awaitCondition { pc in second.state.value.webcamPeers }
                second.startWebcam(pc)
                awaitCondition {
                    second.state.value.message
                        ?.startsWith("Request declined.") == true
                }
                assertEquals(
                    devices.phoneStore.id,
                    devices.pc.onlyRemoteSession.peerId,
                )
                devices.phone.stopRemote(pc, RemoteFeature.Webcam)
                devices.pc.awaitNoRemoteSessions()
                second.startWebcam(pc)
                awaitCondition {
                    devices.pc.state.value.remoteSessions
                        .singleOrNull()
                        ?.peerId == store.id
                }
            } finally {
                second.close()
            }
        }
    }

    @Test
    fun screenRequestRequiresPhoneConsentAndClearsFramesOnStop() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pc = devices.pcStore.id
            val phone = devices.phoneStore.id
            awaitCondition { pc in devices.phone.state.value.remotePeers }
            devices.pc.requestRemote(phone, RemoteFeature.Screen)
            devices.phone.awaitRemotePhase(RemotePhase.AwaitingConsent)
            devices.phone.sendScreenFrame(
                pc,
                byteArrayOf(1, 2, 3),
                devices.phone.onlyRemoteSession.id,
            )
            assertTrue(
                devices.pc.state.value.screenFrames
                    .isEmpty(),
            )
            devices.phone.startScreen(pc)
            devices.pc.awaitRemotePhase(RemotePhase.Active)
            devices.phone.sendScreenFrame(
                pc,
                byteArrayOf(4, 5, 6),
                devices.phone.onlyRemoteSession.id,
            )
            awaitCondition {
                devices.pc.state.value.screenFrames[phone]?.contentEquals(
                    byteArrayOf(
                        4,
                        5,
                        6,
                    ),
                ) == true
            }
            devices.pc.stopRemote(phone, RemoteFeature.Screen)
            devices.phone.awaitNoRemoteSessions()
            assertTrue(
                devices.pc.state.value.screenFrames
                    .isEmpty(),
            )
        }
    }
}
