package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.gamepad.GAMEPAD_KEY_BYTES
import application.phoneconnect.gamepad.GAMEPAD_UPDATE_HZ
import application.phoneconnect.gamepad.GamepadUdpStatus
import application.phoneconnect.model.DevicePlatform
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.IOException
import java.util.UUID

internal class RemoteConsent(
    private val session: RemoteSession,
) {
    fun request(feature: RemoteFeature) {
        synchronized(session) {
            if (!canRequest(feature)) return
            val port =
                if (feature == RemoteFeature.GameMode && session.gamepadUdpEnabled) {
                    try {
                        session.gamepadDatagrams = GamepadDatagramConnection(session.socket)
                    } catch (_: IOException) {
                        session.host.report("Couldn't open the GameMode connection. Check your Wi-Fi and try again.")
                        return
                    }
                    checkNotNull(session.gamepadDatagramSocket).localPort
                } else {
                    null
                }
            val state =
                RemoteSessionState(
                    session.peerId,
                    feature,
                    UUID.randomUUID().toString(),
                    RemotePhase.Requesting,
                    gamepadUdp = port?.let { GamepadUdpStatus() },
                )
            session.update(feature, state)
            session.enqueue {
                writeRemoteCommand("REMOTE_REQUEST", feature, state.id)
                if (port != null) {
                    writeShort(port)
                    writeShort(GAMEPAD_UPDATE_HZ)
                }
            }
            expireRequest(state)
        }
    }

    private fun canRequest(feature: RemoteFeature): Boolean {
        val idle = !session.closed && !session.states.containsKey(feature)
        val matchingPlatform = feature.startsOnPhone() == (session.platform == DevicePlatform.Android)
        return idle && session.supports(feature) && matchingPlatform
    }

    private fun expireRequest(state: RemoteSessionState) {
        val feature = state.feature
        session.scope.launch {
            delay(REMOTE_CONSENT_TIMEOUT_MILLIS)
            synchronized(session) {
                if (session.states[feature]?.id == state.id &&
                    session.states[feature]?.phase != RemotePhase.Active
                ) {
                    session.stop(feature)
                    session.host.report("The request timed out. Try again from the ${feature.name} tab.")
                }
            }
        }
    }

    fun approve(
        feature: RemoteFeature,
        approve: Boolean,
    ) {
        synchronized(session) {
            val state = session.states[feature]?.takeIf { it.phase == RemotePhase.AwaitingConsent } ?: return
            if (feature == RemoteFeature.GameMode && approve) {
                session.gamepadControl.approveGamepad(state)
                return
            }
            val accepted = approve && (feature != RemoteFeature.Control || session.host.claim(RemoteFeature.Control))
            replyToRequest(state, accepted)
            if (approve &&
                !accepted
            ) {
                session.host.report("Another phone is controlling this PC. Stop that session first.")
            }
        }
    }

    fun replyToRequest(
        state: RemoteSessionState,
        accepted: Boolean,
        udpPort: Int = 0,
        udpKey: ByteArray? = null,
    ) {
        session.update(state.feature, if (accepted) state.copy(phase = RemotePhase.Active) else null)
        session.enqueue {
            writeRemoteCommand(if (accepted) "REMOTE_ACCEPT" else "REMOTE_REJECT", state.feature, state.id)
            if (udpKey != null) {
                writeShort(udpPort)
                write(udpKey)
            }
        }
    }

    fun receiveRequest(input: DataInputStream) {
        val feature = RemoteFeature.valueOf(input.readUTF())
        require(session.supports(feature))
        val id = input.readSessionId()
        require(feature.startsOnPhone() == (session.platform == DevicePlatform.Windows))
        val port = if (feature == RemoteFeature.GameMode && session.gamepadUdpEnabled) input.readGamepadPort() else null
        val udp =
            port?.let {
                val hz = input.readUnsignedShort()
                require(hz == GAMEPAD_UPDATE_HZ || hz == LEGACY_GAMEPAD_UPDATE_HZ)
                GamepadUdpStatus(hz)
            }
        synchronized(session) {
            if (session.closed) return
            if (session.states.containsKey(feature)) {
                session.enqueue {
                    writeRemoteCommand("REMOTE_REJECT", feature, id)
                }

                return
            }
            if (port != null) session.gamepadPhonePort = port
            session.update(
                feature,
                RemoteSessionState(session.peerId, feature, id, RemotePhase.AwaitingConsent, gamepadUdp = udp),
            )
            val allowed =
                when (feature) {
                    RemoteFeature.Control -> session.host.canAutomatically(RemoteFeature.Control)
                    RemoteFeature.GameMode -> session.host.canAutomatically(RemoteFeature.GameMode)
                    else -> false
                }
            if (allowed) approve(feature, true)
        }
    }

    fun receiveResponse(
        command: String,
        input: DataInputStream,
    ) {
        val feature = RemoteFeature.valueOf(input.readUTF())
        val id = input.readSessionId()
        val port =
            if (command == "REMOTE_ACCEPT" && feature == RemoteFeature.GameMode && session.gamepadUdpEnabled) {
                require(session.platform == DevicePlatform.Android)
                input.readGamepadPort()
            } else {
                null
            }
        val key = port?.let { ByteArray(GAMEPAD_KEY_BYTES).also(input::readFully) }
        synchronized(session) {
            if (session.closed) return
            val state = session.states[feature]
            if (state?.id != id) return
            if (command == "REMOTE_ACCEPT" && state.phase == RemotePhase.Requesting) {
                acceptResponse(state, port, key)
            } else if (command != "REMOTE_ACCEPT") {
                session.release(feature)
                session.update(feature, null)
                if (command ==
                    "REMOTE_REJECT"
                ) {
                    session.host.report("Request declined. You can try again from ${feature.name}.")
                }
            }
        }
    }

    private fun acceptResponse(
        state: RemoteSessionState,
        port: Int?,
        key: ByteArray?,
    ) {
        val feature = state.feature
        if (feature == RemoteFeature.Webcam && !session.host.claim(RemoteFeature.Webcam)) {
            session.stop(feature)
            session.host.report("Another phone is using the webcam. Stop that session first.")
        } else if (port == null || session.gamepadControl.startGamepadSender(state, port, checkNotNull(key))) {
            session.update(feature, state.copy(phase = RemotePhase.Active))
        }
    }
}
