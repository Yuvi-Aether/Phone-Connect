package application.phoneconnect.files.transport

import application.phoneconnect.files.IncomingFile
import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.protocol.protocolInput
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileTransferCancellationTest {
    @Test
    fun cancelledSourceReleasesTheOutgoingTransfer() =
        runBlocking {
            TransferFixture().use { fixture ->
                val sending =
                    assertNotNull(
                        fixture.files.send("cancelled.txt", 1) {
                            throw CancellationException("Source cancelled")
                        },
                    )
                val id =
                    fixture.progress
                        .first()
                        .request.id
                fixture.handle("FILE_ACCEPT") { writeUTF(id) }
                withTimeout(TEST_TIMEOUT_MILLIS) { sending.join() }

                assertTrue(sending.isCancelled)
                assertEquals(TransferStatus.Cancelled, fixture.progress.last().status)
                assertFalse(fixture.progress.last().isActive)

                val next = assertNotNull(fixture.files.send("next.txt", 0) { byteArrayOf().inputStream() })
                next.cancel()
                withTimeout(TEST_TIMEOUT_MILLIS) { next.join() }
            }
        }

    @Test
    fun cancelledSaveNotifiesTheSenderAndRemovesTheTemporaryFile() {
        TransferFixture(cancelSave = true).use { fixture ->
            val id = UUID.randomUUID().toString()
            fixture.handle("FILE_OFFER") {
                writeUTF(id)
                writeUTF("cancelled.txt")
                writeLong(0)
            }
            fixture.files.decide(assertNotNull(fixture.incoming).id, true)
            fixture.handle("FILE_END") { writeUTF(id) }

            assertTrue(fixture.flushed.tryAcquire(2, TEST_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS))
            assertEquals(listOf("FILE_ACCEPT", "FILE_FAILED"), fixture.acknowledgements())
            assertEquals(TransferStatus.Failed, fixture.progress.last().status)
            assertTrue(
                fixture.directory
                    .listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
        }
    }

    private class TransferFixture(
        cancelSave: Boolean = false,
    ) : AutoCloseable {
        val directory: File = createTempDirectory("phone-connect-cancellation-").toFile()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val socket = Socket()
        val flushed = Semaphore(0)
        private val bytes =
            object : ByteArrayOutputStream() {
                override fun flush() {
                    flushed.release()
                }
            }
        private val output = DataOutputStream(bytes)
        private val peer = DeviceIdentity(UUID.randomUUID().toString(), "Test PC", DevicePlatform.Windows)
        val progress = CopyOnWriteArrayList<TransferProgress>()
        var incoming: IncomingFile? = null
        val files =
            Files(
                socket,
                output,
                peer,
                FileTransferHost(
                    directory,
                    scope,
                    UUID.randomUUID().toString(),
                    publish = { _, name ->
                        if (cancelSave) throw CancellationException("Saving cancelled")
                        name
                    },
                    prompt = { offer, show -> incoming = offer.takeIf { show } },
                    report = {},
                    progress = { progress.add(it) },
                ),
            )

        fun handle(
            command: String,
            body: DataOutputStream.() -> Unit,
        ) {
            protocolInput(body).use { input -> assertTrue(files.handle(command, input, peer)) }
        }

        fun acknowledgements(): List<String> =
            DataInputStream(bytes.toByteArray().inputStream()).use { input ->
                buildList {
                    while (input.available() > 0) {
                        add(input.readUTF())
                        input.readUTF()
                    }
                }
            }

        override fun close() {
            files.close()
            scope.cancel()
            output.close()
            socket.close()
            directory.delete()
        }
    }

    private companion object {
        const val TEST_TIMEOUT_MILLIS = 5000L
    }
}
