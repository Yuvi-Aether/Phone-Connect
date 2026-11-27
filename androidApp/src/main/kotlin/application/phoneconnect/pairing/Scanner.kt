package application.phoneconnect.pairing

import androidx.activity.ComponentActivity
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

internal fun ComponentActivity.scanPairingQrCode(controller: PhoneConnectController) {
    val scanner =
        GmsBarcodeScanning.getClient(
            this,
            GmsBarcodeScannerOptions
                .Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build(),
        )
    scanner
        .startScan()
        .addOnSuccessListener { barcode ->
            barcode.rawValue?.let(controller::scanPairingCode)
                ?: controller.reportError("This QR code has no pairing data")
        }.addOnFailureListener {
            controller.reportError(
                "QR scanner unavailable. Update Google Play services, or enter the PC's pairing code.",
            )
        }
}
