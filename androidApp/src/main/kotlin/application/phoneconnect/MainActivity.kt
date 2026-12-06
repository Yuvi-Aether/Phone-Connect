package application.phoneconnect

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import application.phoneconnect.clipboard.copyClipboard
import application.phoneconnect.clipboard.sendClipboard
import application.phoneconnect.connection.ConnectionService
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.needsConnectionService
import application.phoneconnect.control.CapturePermissions
import application.phoneconnect.files.sendSelectedFiles
import application.phoneconnect.gamepad.GamepadActivity
import application.phoneconnect.navigation.App
import application.phoneconnect.navigation.AppSystemBars
import application.phoneconnect.pairing.scanPairingQrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val LOCAL_NETWORK_PERMISSION_API = 37

class MainActivity : ComponentActivity() {
    private lateinit var controller: Controller
    private var orientationBeforeGamepad: Int? = null
    private var gamepadOpen = false
    private val gamepadLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            gamepadOpen = false
            orientationBeforeGamepad?.let { requestedOrientation = it }
            orientationBeforeGamepad = null
        }
    private val capturePermissions = CapturePermissions(this, { controller }, ::requestConnectionNotification)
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
        capturePermissions.restore(savedInstanceState)

        observeConnection()

        setContent {
            val state by controller.state.collectAsState()
            AppSystemBars(state.theme)
            App(
                controller,
                controlBackHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
                onScanQrCode = { scanPairingQrCode(controller) },
                ensureLocalNetworkAccess = ::ensureLocalNetworkAccess,
                onStartWebcam = capturePermissions::startWebcam,
                onOpenUsbSettings = ::openUsbSettings,
                onStartScreen = capturePermissions::startScreen,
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
        capturePermissions.save(outState)
    }

    private fun observeConnection() {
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
    }

    private fun openUsbSettings() {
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
    }

    private fun ensureLocalNetworkAccess(action: () -> Unit) {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= LOCAL_NETWORK_PERMISSION_API &&
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        ) {
            afterNetworkPermission = action
            localNetworkPermission.launch(permission)
        } else {
            action()
        }
    }

    private fun requestConnectionNotification() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val preferences = getSharedPreferences("connection_notification", MODE_PRIVATE)
        if (!preferences.getBoolean("requested", false)) {
            preferences.edit { putBoolean("requested", true) }
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
