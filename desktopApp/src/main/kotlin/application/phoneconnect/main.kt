package application.phoneconnect

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import application.phoneconnect.pairing.PairingQrView

fun main() = application {
    val startup = remember { runCatching { createDesktopController() } }
    val controller = startup.getOrNull()
    DisposableEffect(controller) { onDispose { controller?.close() } }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Phone Connect",
    ) {
        if (controller != null) App(controller, qrContent = { PairingQrView(it) })
        else StartupFailure(startup.exceptionOrNull()?.message ?: "Device storage is unavailable")
    }
}
