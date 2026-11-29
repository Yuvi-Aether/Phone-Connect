package application.phoneconnect.files.transport

import application.phoneconnect.files.FileDetails
import kotlinx.coroutines.CompletableDeferred
import java.util.UUID

internal class FileBatchDelivery(
    val files: List<FileDetails>,
) {
    val id: String = UUID.randomUUID().toString()
    val accepted = CompletableDeferred<Boolean>()
}
