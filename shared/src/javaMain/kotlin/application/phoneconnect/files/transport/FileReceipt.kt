package application.phoneconnect.files.transport

import application.phoneconnect.files.IncomingFile
import kotlinx.coroutines.Job
import java.io.File
import java.io.OutputStream

internal class FileReceipt(
    val offer: IncomingFile,
    val wireId: String,
    val progress: TransferProgressTracker,
) {
    var temporary: File? = null
    var stream: OutputStream? = null
    var buffer: ByteArray? = null
    var remaining = offer.size
    var timeout: Job? = null
    var cancelled = false
}
