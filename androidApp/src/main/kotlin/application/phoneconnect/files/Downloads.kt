package application.phoneconnect.files

import android.app.Application
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

private const val COPY_BUFFER_BYTES = 256 * 1024

internal fun saveDownload(
    app: Application,
    source: File,
    name: String,
): String {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        val folder = checkNotNull(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
        val target = File(folder, "${java.util.UUID.randomUUID()}-$name")
        var saved = false
        try {
            source.copyTo(target)
            saved = true
        } finally {
            if (!saved) target.delete()
        }
        return folder.absolutePath
    }
    val resolver = app.contentResolver
    val folder = "${Environment.DIRECTORY_DOWNLOADS}/Phone Connect"
    val uri =
        checkNotNull(
            resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            ),
        )
    var published = false
    try {
        resolver.openOutputStream(uri).use { output ->
            checkNotNull(output)
            source.inputStream().use { it.copyTo(output, COPY_BUFFER_BYTES) }
        }
        check(
            resolver.update(
                uri,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                },
                null,
                null,
            ) == 1,
        )
        published = true
    } finally {
        if (!published) resolver.delete(uri, null, null)
    }
    return folder
}
