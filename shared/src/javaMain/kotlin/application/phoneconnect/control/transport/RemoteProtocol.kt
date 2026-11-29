package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

internal const val MAX_SCREEN_BYTES = 2 * 1024 * 1024
internal const val REMOTE_CONSENT_TIMEOUT_MILLIS = 60_000L
internal const val GAMEPAD_WATCHDOG_INTERVAL_MILLIS = 250L
internal const val LEGACY_GAMEPAD_UPDATE_HZ = 120

internal fun RemoteFeature.startsOnPhone() = this == RemoteFeature.Control || this == RemoteFeature.GameMode

internal fun DataInputStream.readSessionId(): String = readUTF().also { require(UUID.fromString(it).toString() == it) }

internal fun DataInputStream.readGamepadPort(): Int = readUnsignedShort().also { require(it != 0) }

internal fun DataOutputStream.writeRemoteCommand(
    command: String,
    feature: RemoteFeature,
    id: String,
) {
    writeUTF(command)
    writeUTF(feature.name)
    writeUTF(id)
}
