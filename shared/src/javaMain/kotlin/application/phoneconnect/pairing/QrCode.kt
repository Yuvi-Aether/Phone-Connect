package application.phoneconnect.pairing

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

data class QrCode(
    val size: Int,
    val darkModules: List<Boolean>,
)

fun pairingQrCode(payload: String): QrCode {
    val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, 1, 1)
    return QrCode(
        matrix.width,
        List(matrix.width * matrix.height) { index ->
            matrix[index % matrix.width, index / matrix.width]
        },
    )
}
