package application.phoneconnect.connection.peers

import application.phoneconnect.clipboard.CLIPBOARD_HISTORY_LIMIT
import application.phoneconnect.clipboard.transport.Clipboard
import application.phoneconnect.model.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import java.io.DataOutputStream
import javax.net.ssl.SSLSocket

internal class ClipboardPeers(
    private val peers: PeerSessions,
) {
    fun attachClipboard(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
    ): Clipboard {
        val clipboard =
            Clipboard(socket, output, peers.scope, remote, { received ->
                // Serialize receipts across peers so the clipboard matches the newest history item.
                synchronized(peers.clipboardReceiptLock) {
                    peers.mutableState.update { state ->
                        state.copy(
                            clipboardHistory =
                                (listOf(received) + state.clipboardHistory.filterNot { it.id == received.id }).take(
                                    CLIPBOARD_HISTORY_LIMIT,
                                ),
                        )
                    }
                    if (peers.mutableState.value.autoCopyClipboard && peers.copyReceivedClipboard != null) {
                        try {
                            peers.copyReceivedClipboard.invoke(received.text)
                            peers.reportError("Clipboard from ${received.sender.name} is ready to paste.")
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            peers.reportError(
                                "Received clipboard text. Automatic copy failed; use Copy in clipboard history.",
                            )
                        }
                    }
                }
            }, ::refreshClipboardState, peers::reportError)
        peers.clipboardSessions[socket] = clipboard
        refreshClipboardState()
        return clipboard
    }

    fun refreshClipboardState() {
        peers.mutableState.update { state ->
            val active =
                peers.sessions.mapNotNull { (id, socket) -> peers.clipboardSessions[socket]?.let { id to it } }
            state.copy(
                clipboardPeers = active.map { (id, _) -> id }.toSet(),
                clipboardSending =
                    active
                        .filter { (_, clipboard) -> clipboard.isSending }
                        .map { (id, _) -> id }
                        .toSet(),
            )
        }
    }

    fun sendClipboard(
        deviceId: String,
        text: String,
    ): Boolean {
        val clipboard = peers.sessions[deviceId]?.let(peers.clipboardSessions::get)
        if (clipboard == null) {
            peers.reportError(
                if (peers.sessions.containsKey(deviceId)) {
                    "Update Phone Connect on both devices to share clipboard text."
                } else {
                    "Connect to the device before sending the clipboard."
                },
            )
        } else {
            return clipboard.send(text)
        }
        return false
    }

    fun dismissClipboard(id: String) {
        peers.mutableState.update { state ->
            state.copy(clipboardHistory = state.clipboardHistory.filterNot { it.id == id })
        }
    }

    fun clearClipboardHistory() {
        peers.mutableState.update { it.copy(clipboardHistory = emptyList()) }
    }
}
