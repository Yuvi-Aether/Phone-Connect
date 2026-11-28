package application.phoneconnect

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import application.phoneconnect.clipboard.copyClipboard
import application.phoneconnect.clipboard.sendClipboard
import application.phoneconnect.connection.ConnectionService
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.needsConnectionService
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.ScreenCaptureService
import application.phoneconnect.files.sendSelectedFiles
import application.phoneconnect.gamepad.GamepadActivity
import application.phoneconnect.navigation.App
import application.phoneconnect.navigation.AppSystemBars
import application.phoneconnect.pairing.scanPairingQrCode
import application.phoneconnect.webcam.CameraService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var controller: Controller
    private var orientationBeforeGamepad: Int? = null
    private var gamepadOpen = false
    private val gamepadLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { gamepadOpen = false }
    private var cameraPeer: String? = null
    private var cameraRequest: String? = null
    private var frontCamera = true
    private val cameraPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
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
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val peer = capturePeer
            val request = captureRequest
            capturePeer = null
            captureRequest = null
            if (peer != null && result.resultCode == Activity.RESULT_OK && result.data != null) {
                try {
                    ScreenCaptureService.start(this, peer, result.data!!, request)
                } catch (_: RuntimeException) {
                    controller.reportError("Screen sharing could not start. Try again from Screen.")
                    controller.approveRemote(peer, RemoteFeature.Screen, false)
                }
            } else if (peer != null) {
                controller.approveRemote(peer, RemoteFeature.Screen, false)
                controller.reportError("Screen sharing was cancelled.")
            }
        }
    private var fileRecipient: String? = null
    private val filePicker =
        registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
            val peer = fileRecipient
            fileRecipient = null
            if (uris.isNotEmpty() && peer != null) {
                lifecycleScope.launch(Dispatchers.IO) {
                    contentResolver.sendSelectedFiles(controller, peer, uris)
                }
            }
        }
    private var afterNetworkPermission: (() -> Unit)? = null
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val action = afterNetworkPermission
            afterNetworkPermission = null
            if (granted) {
                action?.invoke()
            } else {
                controller.reportError("Allow local network access in Android Settings to connect to your PC.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val startup = (application as PhoneConnectApplication).startup
        if (startup.isFailure) {
            setContent {
                StartupFailure(
                    startup.exceptionOrNull()?.message ?: "Device storage is unavailable",
                )
            }
            return
        }
        controller = startup.getOrThrow()
        orientationBeforeGamepad =
            savedInstanceState
                ?.takeIf { it.containsKey("orientationBeforeGamepad") }
                ?.getInt("orientationBeforeGamepad")
        gamepadOpen = savedInstanceState?.getBoolean("gamepadOpen") == true
        fileRecipient = savedInstanceState?.getString("fileRecipient")
        capturePeer = savedInstanceState?.getString("capturePeer")
        captureRequest = savedInstanceState?.getString("captureRequest")
        cameraPeer = savedInstanceState?.getString("cameraPeer")
        cameraRequest = savedInstanceState?.getString("cameraRequest")
        frontCamera = savedInstanceState?.getBoolean("frontCamera", true) ?: true

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                controller.state
                    .map { it.needsConnectionService() }
                    .distinctUntilChanged()
                    .collect { active ->
                        if (active) {
                            try {
                                ConnectionService.start(this@MainActivity)
                                requestConnectionNotification()
                            } catch (_: RuntimeException) {
                                controller.reportError(
                                    "Background connection unavailable. Keep Phone Connect open and reconnect.",
                                )
                            }
                        }
                    }
            }
        }

        setContent {
            val state by controller.state.collectAsState()
            AppSystemBars(state.theme)
            App(
                controller,
                controlBackHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                onScanQrCode = { scanPairingQrCode(controller) },
                ensureLocalNetworkAccess = ::ensureLocalNetworkAccess,
                onStartWebcam = { peer, front ->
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
                        if (checkSelfPermission(android.Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                        ) {
                            startCamera()
                        } else {
                            cameraPermission.launch(android.Manifest.permission.CAMERA)
                        }
                    } else {
                        controller.reportError("Stop the current webcam session first.")
                    }
                },
                onOpenUsbSettings = {
                    try {
                        startActivity(
                            Intent().setClassName(
                                "com.android.settings",
                                "com.android.settings.TetherSettings",
                            ),
                        )
                    } catch (_: RuntimeException) {
                        try {
                            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                        } catch (_: RuntimeException) {
                            controller.reportError(
                                "Open Android Settings and enable USB tethering under Hotspot or Connections.",
                            )
                        }
                    }
                },
                onStartScreen = { peer ->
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
                                getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent(),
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
                },
                onSendClipboard = { peer -> sendClipboard(controller, peer) },
                onCopyClipboard = { text -> copyClipboard(controller, text) },
                onOpenGamepad = ::openGamepad,
                onSendFile = { peer ->
                    fileRecipient = peer
                    filePicker.launch("*/*")
                },
            )
        }
    }

    private fun openGamepad() {
        if (orientationBeforeGamepad == null) orientationBeforeGamepad = requestedOrientation
        gamepadOpen = true
        requestedOrientation =
            if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            }
        gamepadLauncher.launch(Intent(this, GamepadActivity::class.java))
    }

    override fun onStop() {
        super.onStop()
        if (!gamepadOpen && !isChangingConfigurations) {
            orientationBeforeGamepad?.let { requestedOrientation = it }
            orientationBeforeGamepad = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        orientationBeforeGamepad?.let { outState.putInt("orientationBeforeGamepad", it) }
        outState.putBoolean("gamepadOpen", gamepadOpen)
        outState.putString("fileRecipient", fileRecipient)
        outState.putString("capturePeer", capturePeer)
        outState.putString("captureRequest", captureRequest)
        outState.putString("cameraPeer", cameraPeer)
        outState.putString("cameraRequest", cameraRequest)
        outState.putBoolean("frontCamera", frontCamera)
    }

    private fun startCamera() {
        val peer = cameraPeer ?: return
        val request = cameraRequest
        cameraPeer = null
        cameraRequest = null
        try {
            CameraService.start(this, peer, frontCamera, request)
            requestConnectionNotification()
        } catch (_: RuntimeException) {
            controller.approveRemote(peer, RemoteFeature.Webcam, false)
            controller.reportError("Webcam could not start. Keep Phone Connect open and try again.")
        }
    }

    private fun ensureLocalNetworkAccess(action: () -> Unit) {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            afterNetworkPermission = action
            localNetworkPermission.launch(permission)
        } else {
            action()
        }
    }

    private fun requestConnectionNotification() {
        if (Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val preferences = getSharedPreferences("connection_notification", MODE_PRIVATE)
        if (!preferences.getBoolean("requested", false)) {
            preferences.edit().putBoolean("requested", true).apply()
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
