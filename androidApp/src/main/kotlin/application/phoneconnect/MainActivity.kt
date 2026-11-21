package application.phoneconnect

import android.os.Bundle
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.os.Build
import android.provider.OpenableColumns
import application.phoneconnect.connection.LanController
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var controller: LanController
    private var fileRecipient: String? = null
    private val filePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val peer = fileRecipient
        fileRecipient = null
        if (uri != null && peer != null) lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val (name, size) = checkNotNull(contentResolver.query(uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)).use {
                    check(it.moveToFirst() && !it.isNull(1))
                    checkNotNull(it.getString(0)) to it.getLong(1)
                }
                controller.sendFile(peer, name, size) { checkNotNull(contentResolver.openInputStream(uri)) }
            }.onFailure { controller.reportError("Couldn't read this file's name or size.") }
        }
    }
    private var afterNetworkPermission: (() -> Unit)? = null
    private val localNetworkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = afterNetworkPermission
        afterNetworkPermission = null
        if (granted) action?.invoke()
        else controller.reportError("Allow local network access in Android Settings to connect to your PC.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val viewModel = ViewModelProvider(this)[PhoneConnectViewModel::class.java]
        val startup = viewModel.startup
        if (startup.isFailure) {
            setContent { StartupFailure(startup.exceptionOrNull()?.message ?: "Device storage is unavailable") }
            return
        }
        controller = startup.getOrThrow()
        fileRecipient = savedInstanceState?.getString("fileRecipient")

        setContent {
            App(controller, onScanQrCode = ::scanQrCode, ensureLocalNetworkAccess = ::ensureLocalNetworkAccess,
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
    private fun scanQrCode() {
        val scanner = GmsBarcodeScanning.getClient(this, GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build())
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                barcode.rawValue?.let(controller::scanPairingCode)
                    ?: controller.reportError("This QR code has no pairing data")
            }
            .addOnFailureListener {
                controller.reportError("QR scanner unavailable. Update Google Play services, or enter the PC's pairing code.")
            }
    }

}
