package application.phoneconnect.clipboard

import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import kotlinx.coroutines.CancellationException
import java.nio.charset.CharacterCodingException

internal data class ClipboardSnapshot(
    val sequence: Long,
    val text: String?,
    val ownedByPhoneConnect: Boolean = false,
)

internal interface ClipboardChangeSource {
    fun sequence(): Long

    fun snapshot(): ClipboardSnapshot
}

internal fun AppState.syncRecipients(): Set<String> {
    val connected =
        connections.filter { it.status == ConnectionStatus.Connected }.map { it.deviceId }.toSet()
    return trustedDevices
        .filter {
            it.identity.platform == DevicePlatform.Android && it.identity.id in connected &&
                it.identity.id in clipboardPeers
        }.map { it.identity.id }
        .toSet()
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

    fun poll(state: AppState) {
        val recipients = state.syncRecipients()
        if (state.device.platform != DevicePlatform.Windows || !state.syncClipboardToPhone || recipients.isEmpty()) {
            sequence = null
            clearPending()
        } else {
            pollActive(state, recipients)
        }
    }

    private fun pollActive(
        state: AppState,
        recipients: Set<String>,
    ) {
        val current = source.sequence()
        if (current == 0L) return
        if (sequence == null) {
            // Starting, reconnecting, or enabling sync must not share an existing clipboard.
            sequence = current
            return
        }
        pendingRecipients.retainAll(recipients)
        if (sequence != current) {
            readPending(recipients)
        }
        sendPending(state)
    }

    private fun readPending(recipients: Set<String>) {
        clearPending()
        val snapshot =
            try {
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
            if (text.isValidClipboardText()) {
                pendingText = text
                pendingRecipients.addAll(recipients)
            } else {
                report("Clipboard sync supports plain text up to 1 MiB. This item was not synced.")
            }
        }
    }

    private fun sendPending(state: AppState) {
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

private fun String.isValidClipboardText(): Boolean =
    length <= MAX_CLIPBOARD_BYTES &&
        try {
            encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_CLIPBOARD_BYTES
        } catch (_: CharacterCodingException) {
            false
        }
