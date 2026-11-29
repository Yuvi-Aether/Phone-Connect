package application.phoneconnect.control.transport

import application.phoneconnect.control.InputKind
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteInput
import application.phoneconnect.model.DevicePlatform
import java.io.DataInputStream

internal class RemoteControl(
    private val session: RemoteSession,
) {
    fun sendInput(input: RemoteInput) {
        if (session.platform != DevicePlatform.Android) return
        val state = session.active(RemoteFeature.Control) ?: return
        if (!session.inputQueue.trySend(state.id to input).isSuccess) {
            session.stop(RemoteFeature.Control)
            session.host.report("Control stopped because the connection is busy. Start again.")
        }
    }

    fun receiveInput(input: DataInputStream) {
        val id = input.readSessionId()
        val event =
            RemoteInput(
                InputKind.valueOf(input.readUTF()),
                input.readInt(),
                input.readInt(),
                input.readUTF(),
            )
        synchronized(session) {
            if (session.closed) return
            if (session.platform == DevicePlatform.Windows && session.active(RemoteFeature.Control)?.id == id) {
                try {
                    session.host.applyInput(event)
                } catch (_: Exception) {
                    session.stop(RemoteFeature.Control)
                    session.host.report("Windows could not apply input. Control stopped.")
                }
            }
        }
    }
}
