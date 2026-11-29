package application.phoneconnect.clipboard

import application.phoneconnect.pairing.PhoneConnectController
import com.sun.jna.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/** Content is read only after the Windows change counter advances while sync has a recipient. */
internal class ClipboardSync(
    controller: PhoneConnectController,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        if (Platform.isWindows()) {
            scope.launch {
                val pump =
                    ClipboardSyncPump(
                        WindowsClipboardSource(),
                        { peer, text ->
                            val current = controller.state.value
                            scope.isActive && current.syncClipboardToPhone && peer in current.syncRecipients() &&
                                peer !in current.clipboardSending &&
                                controller.sendClipboard(
                                    peer,
                                    text,
                                )
                        },
                        controller::reportError,
                    )
                var readErrorReported = false
                while (true) {
                    try {
                        pump.poll(controller.state.value)
                        readErrorReported = false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (!readErrorReported) {
                            controller.reportError(
                                "Clipboard sync couldn't read the clipboard. Copy the text again.",
                            )
                        }
                        readErrorReported = true
                    } catch (_: LinkageError) {
                        controller.reportError("Automatic clipboard sync is unavailable. Use Send clipboard instead.")
                        break
                    }
                    delay(250.milliseconds)
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
    }
}
