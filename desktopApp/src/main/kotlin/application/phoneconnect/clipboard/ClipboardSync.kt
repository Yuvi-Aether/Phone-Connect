package application.phoneconnect.clipboard

import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingState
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

internal data class ClipboardSnapshot(
    val sequence: Long, val text: String?, val ownedByPhoneConnect: Boolean = false
)

internal interface ClipboardChangeSource {
    fun sequence(): Long
    fun snapshot(): ClipboardSnapshot
}

private fun PairingState.syncRecipients(): Set<String> {
    val connected =
        connections.filter { it.status == ConnectionStatus.Connected }.map { it.deviceId }.toSet()
    return trustedDevices.filter {
        it.identity.platform == DevicePlatform.Android && it.identity.id in connected && it.identity.id in clipboardPeers
    }.map { it.identity.id }.toSet()
}

/** One bounded pending clip, sent once to each phone connected when that clip was copied. */
internal class ClipboardSyncPump(
    private val source: ClipboardChangeSource,
    private val send: (String, String) -> Boolean,
    private val report: (String) -> Unit,
) {
    private var sequence: Long? = null
    private var pendingText: String? = null
    private val pendingRecipients = mutableSetOf<String>()

    fun poll(state: PairingState) {
        val recipients = state.syncRecipients()
        if (state.device.platform != DevicePlatform.Windows || !state.syncClipboardToPhone || recipients.isEmpty()) {
            sequence = null
            clearPending()
            return
        }
        val current = source.sequence()
        if (current == 0L) return
        if (sequence == null) {
            // Starting, reconnecting, or enabling sync must not share an existing clipboard.
            sequence = current
            return
        }
        pendingRecipients.retainAll(recipients)
        if (sequence != current) {
            clearPending()
            val snapshot = try {
                source.snapshot()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                // Another app may still be writing. Retry the latest value on the next poll.
                return
            }
            sequence = snapshot.sequence
            val text = snapshot.text
            if (!snapshot.ownedByPhoneConnect && !text.isNullOrEmpty()) {
                val valid = text.length <= MAX_CLIPBOARD_BYTES && try {
                    text.encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_CLIPBOARD_BYTES
                } catch (_: java.nio.charset.CharacterCodingException) {
                    false
                }
                if (valid) {
                    pendingText = text
                    pendingRecipients.addAll(recipients)
                } else report("Clipboard sync supports plain text up to 1 MiB. This item was not synced.")
            }
        }
        val text = pendingText ?: return
        for (peer in pendingRecipients.toList()) {
            if (peer !in state.clipboardSending && send(peer, text)) pendingRecipients.remove(peer)
        }
        if (pendingRecipients.isEmpty()) clearPending()
    }

    private fun clearPending() {
        pendingText = null
        pendingRecipients.clear()
    }
}

/** Content is read only after the Windows change counter advances while sync has a recipient. */
internal class ClipboardSync(controller: PhoneConnectController) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        if (Platform.isWindows()) scope.launch {
            val pump = ClipboardSyncPump(WindowsClipboardSource(), { peer, text ->
                val current = controller.state.value
                scope.isActive && current.syncClipboardToPhone && peer in current.syncRecipients() && peer !in current.clipboardSending && controller.sendClipboard(
                    peer,
                    text
                )
            }, controller::reportError)
            var readErrorReported = false
            while (true) {
                try {
                    pump.poll(controller.state.value)
                    readErrorReported = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    if (!readErrorReported) controller.reportError("Clipboard sync couldn't read the clipboard. Copy the text again.")
                    readErrorReported = true
                } catch (_: LinkageError) {
                    controller.reportError("Automatic clipboard sync is unavailable. Use Send clipboard instead.")
                    break
                }
                delay(250.milliseconds)
            }
        }
    }

    override fun close() {
        scope.cancel()
    }
}
