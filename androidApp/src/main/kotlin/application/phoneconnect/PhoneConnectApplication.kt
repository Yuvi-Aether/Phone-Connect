package application.phoneconnect

import android.app.Application
import application.phoneconnect.connection.createController

/** One controller shared by the screen and the background connection service. */
class PhoneConnectApplication : Application() {
    val startup by lazy { runCatching { createController(this) } }
}
