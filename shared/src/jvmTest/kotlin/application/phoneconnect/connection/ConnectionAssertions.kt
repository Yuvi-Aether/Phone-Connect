package application.phoneconnect.connection

import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.files.TransferProgress

internal val Controller.onlyTransfer: TransferProgress get() = state.value.transfers.single()
internal val Controller.onlyRemoteSession: RemoteSessionState get() = state.value.remoteSessions.single()

internal fun Controller.awaitRemotePhase(phase: RemotePhase) =
    awaitCondition {
        state.value.remoteSessions
            .singleOrNull()
            ?.phase == phase
    }

internal fun Controller.awaitNoRemoteSessions() = awaitCondition { state.value.remoteSessions.isEmpty() }

internal fun Controller.answerFileOffer(approve: Boolean) =
    approveIncomingFile(
        state.value.incomingFiles
            .single()
            .id,
        approve,
    )
