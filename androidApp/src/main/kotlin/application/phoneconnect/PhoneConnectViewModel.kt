package application.phoneconnect

import android.app.Application
import android.os.Build
import android.os.Environment
import android.content.ContentValues
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import application.phoneconnect.connection.LanController
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.io.File

/** Keep pairing and sockets alive across Activity recreation, and release them with the app owner. */
class PhoneConnectViewModel(application: Application) : AndroidViewModel(application) {
    val startup = runCatching {
        LanController(InstallationStore(File(application.noBackupFilesDir, "phoneconnect"),
            DevicePlatform.Android, "${Build.MANUFACTURER} ${Build.MODEL}"),
            saveDownload = { file, name -> saveAndroidDownload(application, file, name) })
    }

    override fun onCleared() {
        startup.getOrNull()?.close()
    }
}

private fun saveAndroidDownload(app: Application, source: File, name: String): String {
    if (Build.VERSION.SDK_INT < 29) {
        val folder = checkNotNull(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS))
        val target = File(folder, "${java.util.UUID.randomUUID()}-$name")
        try {
            source.copyTo(target)
        } catch (error: Exception) {
            target.delete()
            throw error
        }
        return folder.absolutePath
    }
    val resolver = app.contentResolver
    val folder = "${Environment.DIRECTORY_DOWNLOADS}/Phone Connect"
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }))
    try {
        checkNotNull(resolver.openOutputStream(uri)).use { output ->
            source.inputStream().use { it.copyTo(output, 256 * 1024) }
        }
        check(resolver.update(uri, ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }, null, null) == 1)
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
    return folder
}
