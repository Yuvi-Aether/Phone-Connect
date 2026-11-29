package application.phoneconnect.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import application.phoneconnect.connection.Controller
import kotlinx.coroutines.CancellationException

internal suspend fun ContentResolver.sendSelectedFiles(
    controller: Controller,
    recipientId: String,
    uris: List<Uri>,
) {
    try {
        val files =
            uris.map { uri ->
                val (name, size) =
                    checkNotNull(
                        query(
                            uri,
                            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                            null,
                            null,
                            null,
                        ),
                    ).use {
                        check(it.moveToFirst() && !it.isNull(1))
                        checkNotNull(it.getString(0)) to it.getLong(1)
                    }
                SelectedFile(name, size) { checkNotNull(openInputStream(uri)) }
            }
        controller.sendFiles(recipientId, files)?.join()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        controller.reportError("Couldn't read this file's name or size.")
    }
}
