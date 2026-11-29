package application.phoneconnect.control.transport

import application.phoneconnect.connection.transport.readBlock
import application.phoneconnect.connection.transport.writeBlock
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DevicePlatform
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.util.UUID

internal class RemoteVideo(
    private val session: RemoteSession,
) {
    fun sendFrames(
        queue: Channel<Pair<String, ByteArray>>,
        feature: RemoteFeature,
        command: String,
    ) {
        session.scope.launch {
            for ((id, frame) in queue) {
                if (session.active(feature)?.id == id) {
                    session.send {
                        writeUTF(command)
                        writeUTF(id)
                        writeBlock(frame)
                    }
                }
            }
        }
    }

    fun startScreen() = synchronized(session) { startVideo(RemoteFeature.Screen) }

    fun startWebcam() = synchronized(session) { startVideo(RemoteFeature.Webcam) }

    fun startVideo(feature: RemoteFeature) {
        if (session.closed || !session.supports(feature) || session.platform != DevicePlatform.Android) return
        val state = session.states[feature]
        if (state?.phase == RemotePhase.AwaitingConsent) {
            session.consent.approve(feature, true)
        } else if (state == null) {
            val offer =
                RemoteSessionState(
                    session.peerId,
                    feature,
                    UUID.randomUUID().toString(),
                    RemotePhase.Active,
                )
            session.update(feature, offer)
            session.enqueue {
                writeUTF(if (feature == RemoteFeature.Screen) "SCREEN_START" else "WEBCAM_START")
                writeUTF(offer.id)
            }
        }
    }

    fun sendFrame(
        frame: ByteArray,
        sessionId: String,
    ) = queueFrame(RemoteFeature.Screen, session.frames, frame, sessionId)

    fun sendWebcamFrame(
        frame: ByteArray,
        sessionId: String,
    ) = queueFrame(RemoteFeature.Webcam, session.cameraFrames, frame, sessionId)

    fun queueFrame(
        feature: RemoteFeature,
        queue: Channel<Pair<String, ByteArray>>,
        frame: ByteArray,
        sessionId: String,
    ) {
        if (!session.supports(feature) || session.platform != DevicePlatform.Android ||
            frame.size !in 1..MAX_SCREEN_BYTES
        ) {
            return
        }
        if (session.active(feature)?.id != sessionId) return
        queue.trySend(sessionId to frame)
    }

    fun receiveVideoStart(
        command: String,
        input: DataInputStream,
    ) {
        val feature =
            if (command == "SCREEN_START") RemoteFeature.Screen else RemoteFeature.Webcam
        require(feature != RemoteFeature.Webcam || session.webcamEnabled)
        val id = input.readSessionId()
        require(session.platform == DevicePlatform.Windows)
        synchronized(session) {
            if (session.closed) return
            if (session.states[feature] == null) {
                if (feature == RemoteFeature.Webcam && !session.host.claim(RemoteFeature.Webcam)) {
                    session.enqueue {
                        writeRemoteCommand("REMOTE_REJECT", feature, id)
                    }
                } else {
                    session.update(
                        feature,
                        RemoteSessionState(session.peerId, feature, id, RemotePhase.Active),
                    )
                }
            }
        }
    }

    fun receiveVideoFrame(
        command: String,
        input: DataInputStream,
    ) {
        val feature =
            if (command == "SCREEN_FRAME") RemoteFeature.Screen else RemoteFeature.Webcam
        require(feature != RemoteFeature.Webcam || session.webcamEnabled)
        val id = input.readSessionId()
        val frame = input.readBlock(MAX_SCREEN_BYTES)
        synchronized(session) {
            if (!session.closed && session.platform == DevicePlatform.Windows && session.active(feature)?.id == id) {
                session.host.frameReceived(
                    feature,
                    frame,
                )
            }
        }
    }
}
