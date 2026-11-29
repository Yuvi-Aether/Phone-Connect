package application.phoneconnect.connection.peers

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.VideoActions
import kotlinx.coroutines.flow.update

internal class VideoPeers(
    private val peers: PeerSessions,
) : VideoActions {
    override fun startScreen(peerId: String) {
        peers.control
            .remote(peerId)
            ?.video
            ?.startScreen()
    }

    override fun sendScreenFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) {
        peers.control
            .remote(peerId)
            ?.video
            ?.sendFrame(frame, sessionId)
    }

    override fun startWebcam(peerId: String) {
        peers.control
            .remote(peerId)
            ?.video
            ?.startWebcam()
    }

    override fun sendWebcamFrame(
        peerId: String,
        frame: ByteArray,
        sessionId: String,
    ) {
        peers.control
            .remote(peerId)
            ?.video
            ?.sendWebcamFrame(frame, sessionId)
    }

    override fun setWebcamCamera(frontCamera: Boolean) {
        if (peers.mutableState.value.device.platform != DevicePlatform.Android) return
        peers.mutableState.update { state ->
            state.copy(
                webcamFrontCamera = frontCamera,
                webcamSwitchingCamera =
                    state.webcamSwitchingCamera ||
                        (
                            state.webcamFrontCamera != frontCamera &&
                                state.remoteSessions.any {
                                    it.feature == RemoteFeature.Webcam &&
                                        it.phase == RemotePhase.Active
                                }
                        ),
            )
        }
    }

    override fun setWebcamMirrored(mirrored: Boolean) {
        if (peers.mutableState.value.device.platform == DevicePlatform.Android) {
            peers.mutableState.update {
                it.copy(
                    webcamMirrored = mirrored,
                )
            }
        }
    }

    fun setWebcamSwitchingCamera() {
        peers.mutableState.update { it.copy(webcamSwitchingCamera = true) }
    }

    fun webcamCameraReady(
        frontCamera: Boolean,
        frameRate: Int,
    ) {
        require(frameRate in WEBCAM_FRAME_RATES) { "Unsupported camera frame rate" }
        peers.mutableState.update {
            if (it.webcamFrontCamera == frontCamera) {
                it.copy(
                    webcamFrameRate = frameRate,
                    webcamSwitchingCamera = false,
                )
            } else {
                it
            }
        }
    }
}

private val WEBCAM_FRAME_RATES = setOf(30, 60)
