package application.phoneconnect.connection

import android.app.Application
import android.os.Build
import application.phoneconnect.clipboard.setClipboardText
import application.phoneconnect.files.clearIncompleteDownloads
import application.phoneconnect.files.saveDownload
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.io.File

internal fun createController(application: Application): Controller {
    val directory = File(application.noBackupFilesDir, "phoneconnect")
    clearIncompleteDownloads(directory)
    return Controller(
        InstallationStore(
            directory,
            DevicePlatform.Android,
            "${Build.MANUFACTURER} ${Build.MODEL}",
        ),
        saveDownload = { file, name -> saveDownload(application, file, name) },
        copyReceivedClipboard = application::setClipboardText,
        gamepadEnabled = true,
    )
}
