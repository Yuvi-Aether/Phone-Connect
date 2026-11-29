package application.phoneconnect.control

import application.phoneconnect.model.AppState

internal fun AppState.remoteSession(
    peerId: String,
    feature: RemoteFeature,
): RemoteSessionState? = remoteSessions.find { it.peerId == peerId && it.feature == feature }

internal fun AppState.canStartCapture(
    peerId: String,
    feature: RemoteFeature,
    requestId: String?,
): Boolean {
    val peers =
        when (feature) {
            RemoteFeature.Screen -> remotePeers
            RemoteFeature.Webcam -> webcamPeers
            else -> return false
        }
    val pending = remoteSession(peerId, feature)
    val consentMatches =
        if (requestId == null) {
            pending == null
        } else {
            pending?.id == requestId && pending.phase == RemotePhase.AwaitingConsent
        }
    return peerId in peers && consentMatches
}

internal fun AppState.isRemoteSessionActive(
    peerId: String,
    feature: RemoteFeature,
    sessionId: String?,
): Boolean =
    remoteSessions.any {
        it.peerId == peerId && it.feature == feature && it.id == sessionId && it.phase == RemotePhase.Active
    }
