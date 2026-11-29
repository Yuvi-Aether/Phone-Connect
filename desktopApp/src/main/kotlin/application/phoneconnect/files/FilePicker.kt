package application.phoneconnect.files

import application.phoneconnect.connection.Controller
import com.sun.jna.Native
import com.sun.jna.platform.win32.WinDef.HWND
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.concurrent.thread

internal suspend fun chooseFilesToSend(
    owner: Frame,
    title: String,
): List<File> {
    if (!System.getProperty("os.name").startsWith("Windows")) {
        return withContext(Dispatchers.Swing) {
            val picker = FileDialog(owner, title, FileDialog.LOAD)
            try {
                picker.isMultipleMode = true
                picker.isVisible = true
                picker.files.toList()
            } finally {
                picker.dispose()
            }
        }
    }

    val ownerHandle = HWND(Native.getWindowPointer(owner))
    val result = CompletableDeferred<List<File>>()
    // COM dialogs need their own STA thread so the Compose event thread can keep painting.
    thread(name = "Phone Connect file picker", isDaemon = true) {
        runCatching { showWindowsFilePicker(ownerHandle, title) }
            .fold(result::complete, result::completeExceptionally)
    }
    return result.await()
}

internal suspend fun pickAndSendFiles(
    controller: Controller,
    owner: Frame,
    peerId: String,
) {
    try {
        val recipient =
            controller.state.value.trustedDevices
                .find { it.identity.id == peerId }
                ?.identity
                ?.name
        val title = recipient?.let { "Send files to $it" } ?: "Choose files to send"
        val files =
            chooseFilesToSend(owner, title).map { file ->
                SelectedFile(file.name, file.length(), file::inputStream)
            }
        controller.sendFiles(peerId, files)?.join()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        controller.reportError("Couldn't open the file picker. Please try again.")
    }
}
