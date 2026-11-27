package application.phoneconnect.files

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import application.phoneconnect.connection.Controller

internal fun ContentResolver.sendSelectedFile(
    controller: Controller,
    recipientId: String,
    uri: Uri,
) {
    runCatching {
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
        controller.sendFile(recipientId, name, size) { checkNotNull(openInputStream(uri)) }
    }.onFailure { controller.reportError("Couldn't read this file's name or size.") }
}
