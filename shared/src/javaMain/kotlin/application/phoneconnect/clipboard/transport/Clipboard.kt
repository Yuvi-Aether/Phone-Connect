package application.phoneconnect.clipboard.transport

import application.phoneconnect.clipboard.MAX_CLIPBOARD_BYTES
import application.phoneconnect.clipboard.ReceivedClipboard
import application.phoneconnect.connection.transport.IO_TIMEOUT_MILLIS
import application.phoneconnect.connection.transport.readBlock
import application.phoneconnect.connection.transport.writeBlock
import application.phoneconnect.model.DeviceIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.nio.charset.CharacterCodingException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

/** Transfers text supplied by the apps. System clipboard access stays in the apps. */
internal class Clipboard(
    private val socket: Socket,
    private val output: DataOutputStream,
    private val scope: CoroutineScope,
    private val peer: DeviceIdentity,
    private val onReceived: (ReceivedClipboard) -> Unit,
    private val onStatusChanged: () -> Unit,
    private val report: (String) -> Unit,
) {
    private class Delivery {
        val id: String = UUID.randomUUID().toString()
        val received = CompletableDeferred<Unit>()
    }

    private val closed = AtomicBoolean(false)
    private val pending = AtomicReference<Delivery?>(null)
    val isSending: Boolean get() = pending.get() != null

    fun send(text: String): Boolean {
        val bytes = encodeText(text) ?: return false
        val delivery = reserveDelivery()
        if (delivery != null) {
            onStatusChanged()
            deliver(delivery, bytes)
        }
        return delivery != null
    }

    private fun reserveDelivery(): Delivery? {
        if (closed.get() || !scope.isActive) return null
        val delivery = Delivery()
        return when {
            !pending.compareAndSet(null, delivery) -> {
                report("Wait for the current clipboard send to finish.")
                null
            }

            closed.get() -> {
                pending.compareAndSet(delivery, null)
                null
            }

            else -> {
                delivery
            }
        }
    }

    private fun encodeText(text: String): ByteArray? =
        try {
            require(text.isNotEmpty()) { "The clipboard contains no text." }
            require(text.length <= MAX_CLIPBOARD_BYTES) { "Clipboard text must be at most 1 MiB." }
            text.encodeToByteArray(throwOnInvalidSequence = true).also {
                require(it.size <= MAX_CLIPBOARD_BYTES) { "Clipboard text must be at most 1 MiB." }
            }
        } catch (_: CharacterCodingException) {
            report("Clipboard text contains unsupported characters.")
            null
        } catch (error: IllegalArgumentException) {
            report(error.message ?: "Clipboard text could not be read.")
            null
        }

    private fun deliver(
        delivery: Delivery,
        bytes: ByteArray,
    ) {
        scope
            .launch(Dispatchers.IO) {
                try {
                    sendText(delivery, bytes)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    if (!closed.get()) report("Couldn't send the clipboard. Reconnect and try again.")
                    runCatching { socket.close() }
                } catch (_: Exception) {
                    if (!closed.get()) report("Clipboard delivery could not be confirmed. Try again.")
                }
            }.invokeOnCompletion {
                // Completion also runs if the scope was cancelled before the send could start.
                if (pending.compareAndSet(delivery, null)) onStatusChanged()
            }
    }

    private suspend fun sendText(
        delivery: Delivery,
        bytes: ByteArray,
    ) {
        check(!closed.get())
        report("Sending clipboard to ${peer.name}…")
        synchronized(socket) {
            output.writeUTF("CLIPBOARD_TEXT")
            output.writeUTF(delivery.id)
            output.writeBlock(bytes)
            output.flush()
        }
        val confirmed =
            withTimeoutOrNull(IO_TIMEOUT_MILLIS.milliseconds) {
                delivery.received.await()
                true
            } ?: false
        if (!closed.get()) {
            report(
                if (confirmed) {
                    "Clipboard sent to ${peer.name}."
                } else {
                    "Clipboard delivery could not be confirmed. Try again."
                },
            )
        }
    }

    fun handle(
        command: String,
        input: DataInputStream,
        sender: DeviceIdentity,
    ): Boolean {
        if (command != "CLIPBOARD_TEXT" && command != "CLIPBOARD_RECEIVED") return false
        val id = input.readUTF()
        require(CLIPBOARD_ID.matches(id)) { "Invalid clipboard frame" }
        if (command == "CLIPBOARD_RECEIVED") {
            pending
                .get()
                ?.takeIf { it.id == id }
                ?.received
                ?.complete(Unit)
        } else {
            receiveText(id, input, sender)
        }
        return true
    }

    private fun receiveText(
        id: String,
        input: DataInputStream,
        sender: DeviceIdentity,
    ) {
        val text =
            input.readBlock(MAX_CLIPBOARD_BYTES).decodeToString(throwOnInvalidSequence = true)
        require(text.isNotEmpty()) { "Empty clipboard frame" }
        onReceived(ReceivedClipboard(id, sender, text))
        synchronized(socket) {
            output.writeUTF("CLIPBOARD_RECEIVED")
            output.writeUTF(id)
            output.flush()
        }
    }

    fun close() {
        closed.set(true)
        pending.getAndSet(null)?.received?.cancel()
        onStatusChanged()
    }

    private companion object {
        val CLIPBOARD_ID = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }
}
