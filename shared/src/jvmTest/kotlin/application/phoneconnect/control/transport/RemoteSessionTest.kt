package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.protocol.protocolInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RemoteSessionTest {
    private class Peer(
        platform: DevicePlatform,
    ) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val socket = Socket()
        val flushed = Semaphore(0)
        val output =
            object : ByteArrayOutputStream() {
                override fun flush() {
                    flushed.release()
                }
            }
        val states = ConcurrentHashMap<RemoteFeature, RemoteSessionState>()
        val messages = CopyOnWriteArrayList<String>()
        val frames = CopyOnWriteArrayList<ByteArray>()
        private val dataOutput = DataOutputStream(output)
        val session =
            RemoteSession(
                "test-peer",
                platform,
                socket,
                dataOutput,
                scope,
                object : RemoteSessionHost {
                    override fun publish(
                        feature: RemoteFeature,
                        state: RemoteSessionState?,
                    ) {
                        if (state == null) states.remove(feature) else states[feature] = state
                    }

                    override fun frameReceived(
                        feature: RemoteFeature,
                        bytes: ByteArray,
                    ) {
                        frames.add(bytes)
                    }

                    override fun canAutomatically(feature: RemoteFeature) = false

                    override fun claim(feature: RemoteFeature) = true

                    override fun release(feature: RemoteFeature) = Unit

                    override fun applyInput(input: application.phoneconnect.control.RemoteInput) = Unit

                    override fun report(message: String) {
                        messages.add(message)
                    }
                },
                webcamEnabled = true,
            )

        override fun close() {
            session.close()
            socket.close()
            scope.cancel()
            dataOutput.close()
        }

        fun handle(
            command: String,
            frame: DataOutputStream.() -> Unit,
        ): Boolean = protocolInput(frame).use { session.handle(command, it) }

        fun awaitBlockedWriter() =
            runBlocking {
                val threads =
                    java.lang.management.ManagementFactory
                        .getThreadMXBean()
                val monitor = System.identityHashCode(socket)
                withTimeout(5000) {
                    while (threads.getThreadInfo(threads.allThreadIds).filterNotNull().none {
                            it.threadState == Thread.State.BLOCKED && it.lockInfo?.identityHashCode == monitor
                        }
                    ) {
                        delay(1)
                    }
                }
            }
    }

    @Test
    fun oldCaptureCannotSendIntoANewVideoSession() {
        listOf(RemoteFeature.Screen, RemoteFeature.Webcam).forEach { feature ->
            Peer(DevicePlatform.Android).use { phone ->
                fun start() {
                    if (feature ==
                        RemoteFeature.Screen
                    ) {
                        phone.session.video.startScreen()
                    } else {
                        phone.session.video.startWebcam()
                    }
                }

                fun send(
                    value: Byte,
                    id: String,
                ) {
                    if (feature == RemoteFeature.Screen) {
                        phone.session.video.sendFrame(
                            byteArrayOf(value),
                            id,
                        )
                    } else {
                        phone.session.video.sendWebcamFrame(byteArrayOf(value), id)
                    }
                }
                start()
                val previous = phone.states.getValue(feature).id
                phone.session.stop(feature)
                start()
                val current = phone.states.getValue(feature).id
                assertTrue(phone.flushed.tryAcquire(3, 5, TimeUnit.SECONDS))
                send(99, previous)
                send(42, current)
                assertTrue(phone.flushed.tryAcquire(1, 5, TimeUnit.SECONDS))
                DataInputStream(phone.output.toByteArray().inputStream()).use { input ->
                    val prefix = if (feature == RemoteFeature.Screen) "SCREEN" else "WEBCAM"
                    assertEquals("${prefix}_START", input.readUTF())
                    input.readUTF()
                    assertEquals("REMOTE_STOP", input.readUTF())
                    input.readUTF()
                    input.readUTF()
                    assertEquals("${prefix}_START", input.readUTF())
                    input.readUTF()
                    assertEquals("${prefix}_FRAME", input.readUTF())
                    assertEquals(current, input.readUTF())
                    assertEquals(1, input.readInt())
                    assertEquals(42, input.readByte().toInt())
                    assertEquals(0, input.available())
                }
            }
        }
    }

    @Test
    fun webcamFramesAreBoundToTheActiveConsentSessionAndSizeLimit() {
        Peer(DevicePlatform.Windows).use { pc ->
            val id = UUID.randomUUID().toString()

            fun frame(
                session: String,
                declaredSize: Int = 1,
            ) {
                pc.handle("WEBCAM_FRAME") {
                    writeUTF(session)
                    writeInt(declaredSize)
                    writeByte(42)
                }
            }
            frame(id)
            assertTrue(pc.frames.isEmpty(), "Frames before consent must be ignored")
            pc.handle("WEBCAM_START") { writeUTF(id) }
            frame(UUID.randomUUID().toString())
            assertTrue(pc.frames.isEmpty(), "Another session's frames must be ignored")
            frame(id)
            assertEquals(1, pc.frames.size)
            pc.session.stop(RemoteFeature.Webcam)
            frame(id)
            assertEquals(1, pc.frames.size, "Stopped session frames must be ignored")
            assertFailsWith<IllegalArgumentException> { frame(id, 2 * 1024 * 1024 + 1) }
        }
    }

    @Test
    fun lifecycleCommandsStayOrderedWhenTheWriterIsBusy() {
        listOf(
            DevicePlatform.Android to RemoteFeature.Control,
            DevicePlatform.Windows to RemoteFeature.Screen,
        ).forEach { (platform, feature) ->
            repeat(3) {
                val other =
                    if (platform == DevicePlatform.Android) DevicePlatform.Windows else DevicePlatform.Android
                Peer(platform).use { sender ->
                    Peer(other).use { receiver ->
                        synchronized(sender.socket) {
                            sender.session.consent.request(feature)
                            sender.awaitBlockedWriter()
                            sender.session.stop(feature)
                            sender.session.consent.request(feature)
                            sender.session.stop(feature)
                        }
                        assertTrue(
                            sender.flushed.tryAcquire(4, 5, TimeUnit.SECONDS),
                            "Lifecycle commands did not flush",
                        )
                        val commands = mutableListOf<String>()
                        DataInputStream(sender.output.toByteArray().inputStream()).use { input ->
                            repeat(4) {
                                val command = input.readUTF()
                                commands.add(command)
                                assertTrue(receiver.session.handle(command, input))
                            }
                            assertEquals(0, input.available())
                        }
                        assertEquals(
                            listOf(
                                "REMOTE_REQUEST",
                                "REMOTE_STOP",
                                "REMOTE_REQUEST",
                                "REMOTE_STOP",
                            ),
                            commands,
                        )
                        assertTrue(
                            receiver.states.isEmpty(),
                            "A cancelled request left a stale prompt",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun closingWhileTheWriterIsBusyDropsQueuedCommands() =
        runBlocking {
            Peer(DevicePlatform.Android).use { peer ->
                synchronized(peer.socket) {
                    peer.session.consent.request(RemoteFeature.Control)
                    peer.awaitBlockedWriter()
                    peer.session.close()
                }
                withTimeout(5000) {
                    peer.scope.coroutineContext.job.children
                        .toList()
                        .forEach { it.join() }
                }
                assertEquals(0, peer.output.size())
                assertTrue(peer.states.isEmpty())
            }
        }

    @Test
    fun floodedCommandQueueClosesInsteadOfGrowingWithoutLimit() =
        runBlocking {
            Peer(DevicePlatform.Android).use { peer ->
                synchronized(peer.socket) {
                    repeat(100) {
                        peer.session.consent.request(RemoteFeature.Control)
                        peer.session.stop(RemoteFeature.Control)
                    }
                }
                withTimeout(5000) { while (!peer.socket.isClosed) delay(10) }
                assertTrue(peer.states.isEmpty())
                assertTrue(peer.messages.any { it.contains("busy") })
            }
        }
}
