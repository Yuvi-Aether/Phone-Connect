package application.phoneconnect.connection.peers

import application.phoneconnect.connection.transport.GAMEPAD_GUIDE_PROTOCOL
import application.phoneconnect.connection.transport.GAMEPAD_PROTOCOLS
import application.phoneconnect.connection.transport.GAMEPAD_UDP_PROTOCOL
import application.phoneconnect.connection.transport.WEBCAM_PROTOCOLS
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.control.transport.RemoteSession
import application.phoneconnect.gamepad.GamepadState
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.pairing.RemoteControlActions
import kotlinx.coroutines.flow.update
import java.io.DataOutputStream
import javax.net.ssl.SSLSocket

internal class RemotePeers(
    private val peers: PeerSessions,
) : RemoteControlActions {
    fun attachRemote(
        socket: SSLSocket,
        output: DataOutputStream,
        remote: DeviceIdentity,
        protocol: String,
        trustedPhoneKey: String? = null,
    ): RemoteSession {
        val session =
            RemoteSession(
                peerId = remote.id,
                platform = peers.store.identity().platform,
                socket = socket,
                output = output,
                parent = peers.scope,
                host = RemoteHost(peers, socket, remote.id, trustedPhoneKey),
                webcamEnabled = protocol in WEBCAM_PROTOCOLS,
                gamepadEnabled = protocol in GAMEPAD_PROTOCOLS,
                gamepadGuideEnabled = protocol == GAMEPAD_GUIDE_PROTOCOL || protocol == GAMEPAD_UDP_PROTOCOL,
                gamepadUdpEnabled = protocol == GAMEPAD_UDP_PROTOCOL,
                openGamepad = peers.openGamepad,
            )
        peers.remoteSessions[socket] = session
        refreshRemotePeers()
        return session
    }

    fun updateRemoteState(
        peerId: String,
        feature: RemoteFeature,
        next: RemoteSessionState?,
    ) {
        peers.mutableState.update { state ->
            state.copy(
                remoteSessions =
                    state.remoteSessions.filterNot { it.peerId == peerId && it.feature == feature } +
                        listOfNotNull(
                            next,
                        ),
                screenFrames =
                    if (feature == RemoteFeature.Screen &&
                        next == null
                    ) {
                        state.screenFrames - peerId
                    } else {
                        state.screenFrames
                    },
                webcamFrames =
                    if (feature == RemoteFeature.Webcam &&
                        next == null
                    ) {
                        state.webcamFrames - peerId
                    } else {
                        state.webcamFrames
                    },
                webcamSwitchingCamera =
                    if (feature == RemoteFeature.Webcam &&
                        next == null
                    ) {
                        false
                    } else {
                        state.webcamSwitchingCamera
                    },
            )
        }
    }

    fun claimInput(socket: SSLSocket): Boolean =
        synchronized(peers.inputLock) {
            if (peers.pcInput == null || (peers.inputOwner != null && peers.inputOwner !== socket)) {
                false
            } else {
                peers.inputOwner = socket
                true
            }
        }

    fun releaseInput(socket: SSLSocket) {
        synchronized(peers.inputLock) {
            if (peers.inputOwner === socket) {
                runCatching { peers.pcInput?.release() }
                peers.inputOwner = null
            }
        }
    }

    fun refreshRemotePeers() {
        peers.mutableState.update { state ->
            state.copy(
                remotePeers =
                    peers.sessions
                        .filterValues { peers.remoteSessions.containsKey(it) }
                        .keys
                        .toSet(),
                gamepadPeers =
                    peers.sessions
                        .filterValues { peers.remoteSessions[it]?.gamepadEnabled == true }
                        .keys
                        .toSet(),
                webcamPeers =
                    peers.sessions
                        .filterValues { peers.remoteSessions[it]?.webcamEnabled == true }
                        .keys
                        .toSet(),
            )
        }
    }

    fun remote(peerId: String): RemoteSession? = peers.sessions[peerId]?.let(peers.remoteSessions::get)

    override fun requestRemote(
        peerId: String,
        feature: RemoteFeature,
    ) {
        remote(peerId)?.consent?.request(feature)
            ?: peers.reportError("Connect and update both apps to use ${feature.name}.")
    }

    override fun approveRemote(
        peerId: String,
        feature: RemoteFeature,
        approve: Boolean,
    ) {
        remote(peerId)?.consent?.approve(feature, approve)
    }

    override fun stopRemote(
        peerId: String,
        feature: RemoteFeature,
    ) {
        remote(peerId)?.stop(feature)
    }

    override fun sendRemoteInput(
        peerId: String,
        input: RemoteInput,
    ) {
        remote(peerId)?.control?.sendInput(input)
    }

    fun sendGamepad(
        peerId: String,
        sessionId: String,
        input: GamepadState,
        suspended: Boolean = false,
    ) {
        remote(peerId)?.gamepadControl?.sendGamepad(sessionId, input, suspended)
    }
}
