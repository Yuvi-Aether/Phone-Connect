package application.phoneconnect

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import application.phoneconnect.pairing.PairingQrView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

fun main() = application {
    val startup = remember { runCatching { createDesktopController() } }
    val controller = startup.getOrNull()
    val scope = rememberCoroutineScope()
    var pickerOpen by remember { mutableStateOf(false) }
    DisposableEffect(controller) { onDispose { controller?.close() } }
    Window(
        onCloseRequest = ::exitApplication,
        title = "Phone Connect",
    ) {
        if (controller != null) App(controller, qrContent = { PairingQrView(it) }, onSendFile = { peer ->
            if (!pickerOpen) {
                pickerOpen = true
                scope.launch {
                    try {
                        val recipient = controller.state.value.trustedDevices.find { it.identity.id == peer }?.identity?.name
                        val title = recipient?.let { "Send file to $it" } ?: "Choose a file to send"
                        chooseFileToSend(window, title)?.let { file ->
                            controller.sendFile(peer, file.name, file.length()) { file.inputStream() }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Throwable) {
                        controller.reportError("Couldn't open the file picker. Please try again.")
                    } finally {
                        pickerOpen = false
                    }
                }
            }
        })
        else StartupFailure(startup.exceptionOrNull()?.message ?: "Device storage is unavailable")
    }
}
