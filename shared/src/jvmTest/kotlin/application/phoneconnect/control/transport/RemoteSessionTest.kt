package application.phoneconnect.control.transport

import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemoteSessionState
import application.phoneconnect.model.DevicePlatform
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemoteSessionTest {
    private class Peer(platform: DevicePlatform) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val socket = Socket()
        val flushed = Semaphore(0)
        val output = object : ByteArrayOutputStream() {
            override fun flush() { flushed.release() }
        }
        val states = ConcurrentHashMap<RemoteFeature, RemoteSessionState>()
        val messages = CopyOnWriteArrayList<String>()
        val session = RemoteSession("test-peer", platform, socket, DataOutputStream(output), scope,
            { feature, state -> if (state == null) states.remove(feature) else states[feature] = state },
            {}, { false }, { true }, {}, {}, messages::add)

        override fun close() {
            session.close()
            socket.close()
            scope.cancel()
        }
    }

    @Test
    fun lifecycleCommandsStayOrderedWhenTheWriterIsBusy() {
        listOf(DevicePlatform.Android to RemoteFeature.Control, DevicePlatform.Windows to RemoteFeature.Screen).forEach { (platform, feature) ->
            repeat(3) {
                val other = if (platform == DevicePlatform.Android) DevicePlatform.Windows else DevicePlatform.Android
                Peer(platform).use { sender -> Peer(other).use { receiver ->
                    synchronized(sender.socket) {
                        sender.session.request(feature)
                        Thread.sleep(20)
                        sender.session.stop(feature)
                        sender.session.request(feature)
                        sender.session.stop(feature)
                        Thread.sleep(20)
                    }
                    assertTrue(sender.flushed.tryAcquire(4, 5, TimeUnit.SECONDS), "Lifecycle commands did not flush")
                    val commands = mutableListOf<String>()
                    DataInputStream(sender.output.toByteArray().inputStream()).use { input ->
                        repeat(4) {
                            val command = input.readUTF()
                            commands.add(command)
                            assertTrue(receiver.session.handle(command, input))
                        }
                        assertEquals(0, input.available())
                    }
                    assertEquals(listOf("REMOTE_REQUEST", "REMOTE_STOP", "REMOTE_REQUEST", "REMOTE_STOP"), commands)
                    assertTrue(receiver.states.isEmpty(), "A cancelled request left a stale prompt")
                } }
            }
        }
    }

    @Test
    fun closingWhileTheWriterIsBusyDropsQueuedCommands() = runBlocking {
        Peer(DevicePlatform.Android).use { peer ->
            synchronized(peer.socket) {
                peer.session.request(RemoteFeature.Control)
                Thread.sleep(20)
                peer.session.close()
            }
            withTimeout(5000) { peer.scope.coroutineContext.job.children.toList().forEach { it.join() } }
            assertEquals(0, peer.output.size())
            assertTrue(peer.states.isEmpty())
        }
    }

    @Test
    fun floodedCommandQueueClosesInsteadOfGrowingWithoutLimit() = runBlocking {
        Peer(DevicePlatform.Android).use { peer ->
            synchronized(peer.socket) {
                repeat(100) {
                    peer.session.request(RemoteFeature.Control)
                    peer.session.stop(RemoteFeature.Control)
                }
            }
            withTimeout(5000) { while (!peer.socket.isClosed) delay(10) }
            assertTrue(peer.states.isEmpty())
            assertTrue(peer.messages.any { it.contains("busy") })
        }
    }
}
