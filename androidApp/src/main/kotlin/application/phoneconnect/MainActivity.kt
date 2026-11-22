package application.phoneconnect

import android.os.Bundle
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import application.phoneconnect.clipboard.copyClipboard
import application.phoneconnect.clipboard.sendClipboard
import application.phoneconnect.connection.ConnectionService
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.needsConnectionService
import application.phoneconnect.files.sendSelectedFile
import application.phoneconnect.pairing.scanPairingQrCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var controller: Controller
    private var fileRecipient: String? = null
    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val peer = fileRecipient
        fileRecipient = null
        if (uri != null && peer != null) lifecycleScope.launch(Dispatchers.IO) {
            contentResolver.sendSelectedFile(controller, peer, uri)
        }
    }
    private var afterNetworkPermission: (() -> Unit)? = null
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = afterNetworkPermission
        afterNetworkPermission = null
        if (granted) action?.invoke()
        else controller.reportError("Allow local network access in Android Settings to connect to your PC.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val startup = (application as PhoneConnectApplication).startup
        if (startup.isFailure) {
            setContent { StartupFailure(startup.exceptionOrNull()?.message ?: "Device storage is unavailable") }
            return
        }
        controller = startup.getOrThrow()
        fileRecipient = savedInstanceState?.getString("fileRecipient")

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                controller.state.map { it.needsConnectionService() }.distinctUntilChanged().collect { active ->
                    if (active) {
                        try {
                            ConnectionService.start(this@MainActivity)
                            requestConnectionNotification()
                        } catch (_: RuntimeException) {
                            controller.reportError("Background connection unavailable. Keep Phone Connect open and reconnect.")
                        }
                    }
                }
            }
        }

        setContent {
            App(controller, onScanQrCode = { scanPairingQrCode(controller) }, ensureLocalNetworkAccess = ::ensureLocalNetworkAccess,
                onSendClipboard = { peer -> sendClipboard(controller, peer) },
                onCopyClipboard = { text -> copyClipboard(controller, text) },
                onSendFile = { peer ->
                    fileRecipient = peer
                    filePicker.launch("*/*")
                })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("fileRecipient", fileRecipient)
    }

    private fun ensureLocalNetworkAccess(action: () -> Unit) {
        val permission = "android.permission.ACCESS_LOCAL_NETWORK"
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            afterNetworkPermission = action
            localNetworkPermission.launch(permission)
        } else action()
    }

    private fun requestConnectionNotification() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) return
        val preferences = getSharedPreferences("connection_notification", MODE_PRIVATE)
        if (!preferences.getBoolean("requested", false)) {
            preferences.edit().putBoolean("requested", true).apply()
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
