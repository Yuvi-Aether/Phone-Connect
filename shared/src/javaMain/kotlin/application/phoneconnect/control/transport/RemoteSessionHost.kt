package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.control.RemoteSessionState

internal interface RemoteSessionHost {
    fun publish(
        feature: RemoteFeature,
        state: RemoteSessionState?,
    )

    fun frameReceived(
        feature: RemoteFeature,
        bytes: ByteArray,
    )

    fun canAutomatically(feature: RemoteFeature): Boolean

    fun claim(feature: RemoteFeature): Boolean

    fun release(feature: RemoteFeature)

    fun applyInput(input: RemoteInput)

    fun report(message: String)
}
