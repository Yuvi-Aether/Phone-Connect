package application.phoneconnect

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import application.phoneconnect.connection.LanController
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.io.File

/** Keep pairing and sockets alive across Activity recreation, and release them with the app owner. */
class PhoneConnectViewModel(application: Application) : AndroidViewModel(application) {
    val startup = runCatching {
        LanController(InstallationStore(File(application.noBackupFilesDir, "phoneconnect"),
            DevicePlatform.Android, "${Build.MANUFACTURER} ${Build.MODEL}"))
    }

    override fun onCleared() {
        startup.getOrNull()?.close()
    }
}
