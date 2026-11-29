package application.phoneconnect.connection.peers

import application.phoneconnect.files.SelectedFile
import application.phoneconnect.files.transport.Files
import application.phoneconnect.model.DeviceIdentity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.DataOutputStream
import java.io.InputStream
import javax.net.ssl.SSLSocket

internal class FilePeers(
    private val peers: PeerSessions,
) {
    fun attachFiles(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        batchEnabled: Boolean,
    ): Files? {
        val save = peers.saveDownload ?: return null
        val host =
            application.phoneconnect.files.transport.FileTransferHost(
                directory = peers.store.directory,
                scope = peers.scope,
                localId = peers.store.id,
                publish = save,
                prompt = { offer, show ->
                    peers.mutableState.update { state ->
                        state.copy(
                            incomingFiles =
                                if (show) {
                                    state.incomingFiles + offer
                                } else {
                                    state.incomingFiles.filterNot { it.id == offer.id }
                                },
                        )
                    }
                },
                report = peers::reportError,
                progress = { progress ->
                    peers.mutableState.update { state ->
                        val updated =
                            if (state.transfers.any { it.request.id == progress.request.id }) {
                                state.transfers.map { if (it.request.id == progress.request.id) progress else it }
                            } else {
                                state.transfers + progress
                            }
                        val (active, finished) = updated.partition { it.isActive }
                        state.copy(transfers = finished.takeLast(TRANSFER_HISTORY_LIMIT) + active)
                    }
                },
            )
        return Files(socket, output, remote, host, batchEnabled).also { peers.fileSessions[socket] = it }
    }

    fun sendFile(
        deviceId: String,
        name: String,
        size: Long,
        open: () -> InputStream,
    ): Job? {
        val files = peers.sessions[deviceId]?.let(peers.fileSessions::get)
        if (files == null) {
            peers.reportError(
                if (peers.sessions.containsKey(deviceId)) {
                    "Update Phone Connect on both devices to send files."
                } else {
                    "Connect to the device before sending a file."
                },
            )
            return null
        }
        return files.send(name, size, open)
    }

    fun sendFiles(
        deviceId: String,
        selected: List<SelectedFile>,
    ): Job? =
        when (selected.size) {
            0 -> {
                null
            }

            1 -> {
                selected.single().let { sendFile(deviceId, it.name, it.size, it.open) }
            }

            else -> {
                val files = peers.sessions[deviceId]?.let(peers.fileSessions::get)
                if (files ==
                    null
                ) {
                    peers.reportError("Connect to the device and update both apps before sending multiple files.")
                }
                files?.sendBatch(selected)
            }
        }

    fun approveIncomingFile(
        id: String,
        approve: Boolean,
    ) {
        peers.scope.launch { peers.fileSessions.values.forEach { it.decide(id, approve) } }
    }

    fun cancelTransfer(id: String) {
        peers.scope.launch { peers.fileSessions.values.forEach { it.cancel(id) } }
    }
}

private const val TRANSFER_HISTORY_LIMIT = 10
