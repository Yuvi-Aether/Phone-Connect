package application.phoneconnect.files.transport

import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.TransferProgress
import kotlinx.coroutines.CoroutineScope
import java.io.File

internal class FileTransferHost(
    val directory: File,
    val scope: CoroutineScope,
    val localId: String,
    val publish: (File, String) -> String,
    val prompt: (IncomingFile, Boolean) -> Unit,
    val report: (String) -> Unit,
    val progress: (TransferProgress) -> Unit,
)
