package application.phoneconnect.connection.peers

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.control.transport.RemoteSessionHost
import kotlinx.coroutines.flow.update
import javax.net.ssl.SSLSocket

internal class RemoteHost(
    private val peers: PeerSessions,
    private val socket: SSLSocket,
    private val peerId: String,
    private val trustedPhoneKey: String?,
) : RemoteSessionHost {
    override fun publish(
        feature: RemoteFeature,
        state: RemoteSessionState?,
    ) {
        synchronized(peers.sessions) {
            val current = peers.sessions[peerId]
            if (current == null || current === socket) peers.control.updateRemoteState(peerId, feature, state)
        }
    }

    override fun frameReceived(
        feature: RemoteFeature,
        bytes: ByteArray,
    ) {
        peers.mutableState.update {
            if (feature == RemoteFeature.Webcam) {
                it.copy(webcamFrames = it.webcamFrames + (peerId to bytes))
            } else {
                it.copy(screenFrames = it.screenFrames + (peerId to bytes))
            }
        }
    }

    override fun canAutomatically(feature: RemoteFeature): Boolean =
        peers.store.trustedDevices().any {
            it.identity.id == peerId &&
                when (feature) {
                    RemoteFeature.Control -> {
                        trustedPhoneKey != null && it.publicKey == trustedPhoneKey && it.alwaysAllowControl
                    }

                    RemoteFeature.GameMode -> {
                        trustedPhoneKey != null && it.publicKey == trustedPhoneKey &&
                            it.alwaysAllowGamepad
                    }

                    else -> {
                        false
                    }
                }
        }

    override fun claim(feature: RemoteFeature): Boolean =
        when (feature) {
            RemoteFeature.Control -> {
                peers.control.claimInput(socket)
            }

            RemoteFeature.Webcam -> {
                synchronized(peers.webcamLock) {
                    if (peers.webcamOwner != null && peers.webcamOwner !== socket) {
                        false
                    } else {
                        peers.webcamOwner = socket
                        true
                    }
                }
            }

            else -> {
                false
            }
        }

    override fun release(feature: RemoteFeature) {
        if (feature == RemoteFeature.Control) peers.control.releaseInput(socket)
        if (feature ==
            RemoteFeature.Webcam
        ) {
            synchronized(peers.webcamLock) { if (peers.webcamOwner === socket) peers.webcamOwner = null }
        }
    }

    override fun applyInput(input: RemoteInput) {
        synchronized(peers.inputLock) { if (peers.inputOwner === socket) peers.pcInput?.apply(input) }
    }

    override fun report(message: String) = peers.reportError(message)
}
