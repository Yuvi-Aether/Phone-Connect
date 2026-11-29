package application.phoneconnect.control

import android.app.Activity
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import application.phoneconnect.connection.Controller
import application.phoneconnect.webcam.CameraService

internal class CapturePermissions(
    private val activity: ComponentActivity,
    private val controllerProvider: () -> Controller,
    private val onCameraStarted: () -> Unit,
) {
    private val controller get() = controllerProvider()
    private var cameraPeer: String? = null
    private var cameraRequest: String? = null
    private var frontCamera = true
    private val cameraPermission =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                cameraPeer?.let { controller.approveRemote(it, RemoteFeature.Webcam, false) }
                cameraPeer = null
                cameraRequest = null
                controller.reportError("Allow camera permission to use Webcam. Your camera was not started.")
            }
        }
    private var capturePeer: String? = null
    private var captureRequest: String? = null
    private val capturePermission =
        activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val peer = capturePeer
            val request = captureRequest
            capturePeer = null
            captureRequest = null
            val data = result.data
            if (peer != null && result.resultCode == Activity.RESULT_OK && data != null) {
                try {
                    ScreenCaptureService.start(activity, peer, data, request)
                } catch (_: RuntimeException) {
                    controller.reportError("Screen sharing could not start. Try again from Screen.")
                    controller.approveRemote(peer, RemoteFeature.Screen, false)
                }
            } else if (peer != null) {
                controller.approveRemote(peer, RemoteFeature.Screen, false)
                controller.reportError("Screen sharing was cancelled.")
            }
        }

    fun restore(savedInstanceState: Bundle?) {
        capturePeer = savedInstanceState?.getString("capturePeer")
        captureRequest = savedInstanceState?.getString("captureRequest")
        cameraPeer = savedInstanceState?.getString("cameraPeer")
        cameraRequest = savedInstanceState?.getString("cameraRequest")
        frontCamera = savedInstanceState?.getBoolean("frontCamera", true) ?: true
    }

    fun save(outState: Bundle) {
        outState.putString("capturePeer", capturePeer)
        outState.putString("captureRequest", captureRequest)
        outState.putString("cameraPeer", cameraPeer)
        outState.putString("cameraRequest", cameraRequest)
        outState.putBoolean("frontCamera", frontCamera)
    }

    fun startWebcam(
        peer: String,
        front: Boolean,
    ) {
        if (cameraPeer == null &&
            controller.state.value.remoteSessions.none {
                it.feature == RemoteFeature.Webcam && it.phase == RemotePhase.Active
            }
        ) {
            cameraPeer = peer
            frontCamera = front
            cameraRequest =
                controller.state.value.remoteSessions
                    .find {
                        it.peerId == peer && it.feature == RemoteFeature.Webcam &&
                            it.phase == RemotePhase.AwaitingConsent
                    }?.id
            if (activity.checkSelfPermission(android.Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                startCamera()
            } else {
                cameraPermission.launch(android.Manifest.permission.CAMERA)
            }
        } else {
            controller.reportError("Stop the current webcam session first.")
        }
    }

    fun startScreen(peer: String) {
        if (capturePeer == null &&
            controller.state.value.remoteSessions.none {
                it.feature == RemoteFeature.Screen && it.phase == RemotePhase.Active
            }
        ) {
            capturePeer = peer
            captureRequest =
                controller.state.value.remoteSessions
                    .find {
                        it.peerId == peer && it.feature == RemoteFeature.Screen &&
                            it.phase == RemotePhase.AwaitingConsent
                    }?.id
            try {
                capturePermission.launch(
                    activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(),
                )
            } catch (_: RuntimeException) {
                capturePeer = null
                captureRequest = null
                controller.approveRemote(peer, RemoteFeature.Screen, false)
                controller.reportError("Android screen sharing is unavailable on this device.")
            }
        } else {
            controller.reportError("Stop the current screen sharing session first.")
        }
    }

    private fun startCamera() {
        val peer = cameraPeer ?: return
        val request = cameraRequest
        cameraPeer = null
        cameraRequest = null
        try {
            CameraService.start(activity, peer, frontCamera, request)
            onCameraStarted()
        } catch (_: RuntimeException) {
            controller.approveRemote(peer, RemoteFeature.Webcam, false)
            controller.reportError("Webcam could not start. Keep Phone Connect open and try again.")
        }
    }
}
