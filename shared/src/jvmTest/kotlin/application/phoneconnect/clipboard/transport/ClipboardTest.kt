package application.phoneconnect.clipboard.transport

import application.phoneconnect.clipboard.MAX_CLIPBOARD_BYTES
import application.phoneconnect.clipboard.ReceivedClipboard
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class ClipboardTest {
    private val peer =
        DeviceIdentity("9b053ce0-a232-4d0c-a82f-9353eb40a664", "Test PC", DevicePlatform.Windows)
    private val id = "d04b5ca7-339d-4c11-9e6f-f4605bad224a"

    private class Session(peer: DeviceIdentity) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val flushed = CompletableDeferred<Unit>()
        val output = object : ByteArrayOutputStream() {
            override fun flush() {
                flushed.complete(Unit)
            }
        }
        var received: ReceivedClipboard? = null
        val messages = java.util.concurrent.CopyOnWriteArrayList<String>()
        val clipboard = Clipboard(
            Socket(),
            DataOutputStream(output),
            scope,
            peer,
            { received = it },
            {},
            messages::add
        )

        override fun close() {
            clipboard.close()
            scope.cancel()
        }
    }

    @Test
    fun receivePreservesTextAndAcknowledgesWithoutAccessingSystemClipboard() {
        Session(peer).use { session ->
            val text = "\t  Unicode 世界 👋\r\n "
            val bytes = text.encodeToByteArray()
            val frame = ByteArrayOutputStream().apply {
                DataOutputStream(this).apply { writeUTF(id); writeInt(bytes.size); write(bytes) }
            }
            assertTrue(
                session.clipboard.handle(
                    "CLIPBOARD_TEXT", DataInputStream(frame.toByteArray().inputStream()), peer
                )
            )
            assertEquals(text, session.received?.text)
            DataInputStream(session.output.toByteArray().inputStream()).use {
                assertEquals("CLIPBOARD_RECEIVED", it.readUTF())
                assertEquals(id, it.readUTF())
                assertEquals(0, it.available())
            }
        }
    }

    @Test
    fun malformedFramesAreRejectedBeforeReceivingContent() {
        Session(peer).use { session ->
            for (size in listOf(-1, 0, MAX_CLIPBOARD_BYTES + 1)) {
                val frame = ByteArrayOutputStream().apply {
                    DataOutputStream(this).apply { writeUTF(id); writeInt(size) }
                }
                assertFailsWith<IllegalArgumentException> {
                    session.clipboard.handle(
                        "CLIPBOARD_TEXT", DataInputStream(frame.toByteArray().inputStream()), peer
                    )
                }
            }
            val invalidUtf8 = ByteArrayOutputStream().apply {
                DataOutputStream(this).apply { writeUTF(id); writeInt(1); writeByte(0xFF) }
            }
            assertFailsWith<java.nio.charset.CharacterCodingException> {
                session.clipboard.handle(
                    "CLIPBOARD_TEXT", DataInputStream(invalidUtf8.toByteArray().inputStream()), peer
                )
            }
            assertEquals(null, session.received)
            assertEquals(0, session.output.size())
        }
    }

    @Test
    fun closeReleasesPendingSendAndUnknownFramesAreLeftForOtherFeatures() =
        runBlocking(Dispatchers.IO) {
            Session(peer).use { session ->
                assertFalse(
                    session.clipboard.handle(
                        "PING", DataInputStream(ByteArray(0).inputStream()), peer
                    )
                )
                session.clipboard.send("Pending")
                assertTrue(session.clipboard.isSending)
                session.clipboard.close()
                withTimeout(1000.milliseconds) { while (session.clipboard.isSending) delay(10.milliseconds) }
                assertFalse(session.clipboard.isSending)
            }
        }

    @Test
    fun sendReportsWhetherDeliveryWasAccepted() {
        Session(peer).use { session ->
            assertFalse(session.clipboard.send(""))
            assertTrue(session.clipboard.send("Accepted"))
            assertFalse(session.clipboard.send("Already sending"))
            session.clipboard.close()
            assertFalse(session.clipboard.send("Closed"))
        }
    }

    @Test
    fun cancelledScopeDoesNotLeaveClipboardSending() = runBlocking(Dispatchers.IO) {
        Session(peer).use { session ->
            session.scope.cancel()
            session.clipboard.send("Never started")
            withTimeout(5000.milliseconds) {
                while (session.clipboard.isSending) delay(10.milliseconds)
            }
            assertFalse(session.clipboard.isSending)
            assertEquals(0, session.output.size())
            assertTrue(session.messages.isEmpty())
        }
    }

    @Test
    fun cancellationWhileAwaitingAcknowledgementClearsSendingWithoutReportingFailure() =
        runBlocking(Dispatchers.IO) {
            Session(peer).use { session ->
                session.clipboard.send("Waiting for acknowledgement")
                withTimeout(5000.milliseconds) { session.flushed.await() }
                session.scope.cancel()
                withTimeout(5000.milliseconds) { session.scope.coroutineContext.job.join() }
                assertFalse(session.clipboard.isSending)
                assertEquals(listOf("Sending clipboard to Test PC…"), session.messages.toList())
            }
        }

    @Test
    fun unacknowledgedClipboardTimesOutAndClearsSending() = runBlocking(Dispatchers.IO) {
        Session(peer).use { session ->
            session.clipboard.send("No acknowledgement")
            withTimeout(30_000.milliseconds) {
                while (session.clipboard.isSending) delay(10.milliseconds)
            }
            assertEquals(
                "Clipboard delivery could not be confirmed. Try again.", session.messages.last()
            )
        }
    }

    @Test
    fun blockedSocketWriteLeavesCallerDispatcherResponsive() = runBlocking(Dispatchers.IO) {
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { callerDispatcher ->
            val scope = CoroutineScope(SupervisorJob() + callerDispatcher)
            val writeStarted = CountDownLatch(1)
            val releaseWrite = CountDownLatch(1)
            Socket().use { socket ->
                val output = DataOutputStream(object : OutputStream() {
                    override fun write(value: Int) {
                        writeStarted.countDown()
                        releaseWrite.await()
                    }
                })
                val clipboard = Clipboard(socket, output, scope, peer, {}, {}, {})
                try {
                    clipboard.send("Stalled write")
                    assertTrue(writeStarted.await(5, TimeUnit.SECONDS), "The send should begin")
                    val responsive = CompletableDeferred<Unit>()
                    scope.launch { responsive.complete(Unit) }
                    withTimeout(5000.milliseconds) { responsive.await() }
                } finally {
                    releaseWrite.countDown()
                    clipboard.close()
                    withTimeout(5000.milliseconds) { scope.coroutineContext.job.cancelAndJoin() }
                }
            }
        }
    }
}
