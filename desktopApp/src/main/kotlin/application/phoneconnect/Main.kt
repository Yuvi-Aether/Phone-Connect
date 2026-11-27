package application.phoneconnect

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import application.phoneconnect.clipboard.ClipboardSync
import application.phoneconnect.clipboard.copyClipboard
import application.phoneconnect.clipboard.sendClipboard
import application.phoneconnect.clipboard.setClipboardText
import application.phoneconnect.connection.createController
import application.phoneconnect.control.Input
import application.phoneconnect.control.ScreenViewer
import application.phoneconnect.files.chooseFileToSend
import application.phoneconnect.gamepad.GamepadDriverSetup
import application.phoneconnect.gamepad.WindowsGamepad
import application.phoneconnect.navigation.App
import application.phoneconnect.pairing.PairingQrView
import application.phoneconnect.webcam.CameraView
import application.phoneconnect.webcam.VirtualCamera
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.decodeToImageBitmap

fun main() =
    application {
        val appIcon =
            remember {
                BitmapPainter(
                    checkNotNull(DesktopIconResource::class.java.getResourceAsStream("/icons/phone-connect.png")).use {
                        it.readBytes().decodeToImageBitmap()
                    },
                )
            }
        val startup =
            remember {
                runCatching {
                    createController(
                        ::setClipboardText,
                        Input(),
                        WindowsGamepad::open.takeIf { WindowsGamepad.available },
                    )
                }
            }
        val controller = startup.getOrNull()
        val camera = remember(controller) { controller?.let(::VirtualCamera) }
        val scope = rememberCoroutineScope()
        var pickerOpen by remember { mutableStateOf(false) }
        DisposableEffect(controller) {
            val clipboardSync = controller?.let(::ClipboardSync)
            onDispose {
                clipboardSync?.close()
                camera?.close()
                controller?.close()
            }
        }
        if (controller != null) ScreenViewer(controller, appIcon)
        Window(
            onCloseRequest = ::exitApplication,
            title = "Phone Connect",
            icon = appIcon,
        ) {
            if (controller != null) {
                App(
                    controller,
                    qrContent = { PairingQrView(it) },
                    webcamContent = { if (camera != null) CameraView(camera, controller) },
                    gamepadContent = { GamepadDriverSetup() },
                    onSendClipboard = { peer -> sendClipboard(controller, peer) },
                    onCopyClipboard = { text -> copyClipboard(controller, text) },
                    onSendFile = { peer ->
                        if (!pickerOpen) {
                            pickerOpen = true
                            scope.launch {
                                try {
                                    val recipient =
                                        controller.state.value.trustedDevices
                                            .find { it.identity.id == peer }
                                            ?.identity
                                            ?.name
                                    val title =
                                        recipient?.let { "Send file to $it" } ?: "Choose a file to send"
                                    chooseFileToSend(window, title)?.let { file ->
                                        controller.sendFile(
                                            peer,
                                            file.name,
                                            file.length(),
                                        ) { file.inputStream() }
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
                    },
                )
            } else {
                StartupFailure(startup.exceptionOrNull()?.message ?: "Device storage is unavailable")
            }
        }
    }

private object DesktopIconResource
