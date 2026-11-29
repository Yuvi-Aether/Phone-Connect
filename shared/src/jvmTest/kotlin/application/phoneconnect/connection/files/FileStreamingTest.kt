package application.phoneconnect.connection.files

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyTransfer
import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileStreamingTest {
    @Test
    fun cancellationWhileOpeningASourceCancelsTheTransferWithoutFailingTheConnection() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.pc.sendFile(devices.phoneStore.id, "cancelled.txt", 1) {
                throw kotlinx.coroutines.CancellationException("Source cancelled")
            }
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            devices.phone.answerFileOffer(approve = true)
            awaitCondition {
                devices.pc.state.value.transfers
                    .lastOrNull()
                    ?.status == TransferStatus.Cancelled &&
                    devices.pc.state.value.message == "Cancelled cancelled.txt."
            }
            assertEquals("Cancelled cancelled.txt.", devices.pc.state.value.message)
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isEmpty()
            }
        }
    }

    @Test
    fun filesAboveTwoGiBCanStartStreamingInBothDirections() {
        for (sendFromPc in listOf(true, false)) {
            ConnectionFixture().use { devices ->
                devices.pair()
                val sender = if (sendFromPc) devices.pc else devices.phone
                val receiver = if (sendFromPc) devices.phone else devices.pc
                val receiverStore = if (sendFromPc) devices.phoneStore else devices.pcStore
                val size = 5L * 1024 * 1024 * 1024 + 17
                val opened =
                    java.util.concurrent.atomic
                        .AtomicBoolean()

                fun openSource(): java.io.InputStream {
                    opened.set(true)
                    // Generate a small prefix of a large stream without allocating the whole file.
                    return object : java.io.InputStream() {
                        private var remaining = size

                        override fun read(): Int {
                            if (remaining == 0L) return -1
                            remaining--
                            return 0
                        }

                        override fun read(
                            buffer: ByteArray,
                            offset: Int,
                            length: Int,
                        ): Int =
                            when {
                                length == 0 -> {
                                    0
                                }

                                remaining == 0L -> {
                                    -1
                                }

                                else -> {
                                    Thread.sleep(5)
                                    val count = minOf(remaining, length.toLong()).toInt()
                                    buffer.fill(0, offset, offset + count)
                                    remaining -= count
                                    count
                                }
                            }
                    }
                }
                sender.sendFile(receiverStore.id, "large.bin", size, ::openSource)
                awaitCondition {
                    receiver.state.value.incomingFiles
                        .isNotEmpty()
                }
                val offer =
                    receiver.state.value.incomingFiles
                        .single()
                assertEquals(size, offer.size)
                assertFalse(opened.get())
                receiver.approveIncomingFile(offer.id, true)
                awaitCondition {
                    receiver.onlyTransfer.bytesTransferred > 0
                }
                val progress =
                    receiver.onlyTransfer
                assertEquals(size, progress.request.sizeBytes)
                assertTrue(progress.fraction > 0f && progress.fraction < 1f)
                receiver.cancelTransfer(progress.request.id)
                awaitCondition { sender.state.value.message == "Cancelled large.bin." }
                awaitCondition { receiverStore.directory.listFiles()!!.none { it.extension == "part" } }
                assertEquals(
                    TransferStatus.Cancelled,
                    receiver.onlyTransfer.status,
                )
                assertTrue(isConnected(sender) && isConnected(receiver))
            }
        }
    }

    @Test
    fun bulkTransferPreservesContentsInBothDirections() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val payload = ByteArray(32 * 1024 * 1024 + 17) { (it * 31).toByte() }

            fun transfer(
                sender: Controller,
                receiver: Controller,
                peer: String,
                prefix: String,
            ) {
                val started = System.nanoTime()
                sender.sendFile(peer, "bulk.bin", payload.size.toLong(), payload::inputStream)
                awaitCondition {
                    receiver.state.value.incomingFiles
                        .isNotEmpty()
                }
                receiver.answerFileOffer(approve = true)
                runBlocking {
                    withTimeout(60_000) {
                        while (sender.state.value.message != "Sent bulk.bin.") delay(10)
                    }
                }
                val elapsed = (System.nanoTime() - started) / 1_000_000_000.0
                println("Bulk transfer to $prefix completed at ${payload.size / elapsed / 1024 / 1024} MiB/s")
                assertTrue(
                    payload.contentEquals(
                        File(
                            devices.directory,
                            "$prefix-bulk.bin",
                        ).readBytes(),
                    ),
                )
                val sent =
                    sender.state.value.transfers
                        .last()
                val received =
                    receiver.state.value.transfers
                        .last()
                assertEquals(TransferStatus.Completed, sent.status)
                assertEquals(payload.size.toLong(), sent.bytesTransferred)
                assertEquals(TransferStatus.Completed, received.status)
                assertEquals(payload.size.toLong(), received.bytesTransferred)
            }
            transfer(devices.pc, devices.phone, devices.phoneStore.id, "phone")
            // The next transfer adds to the existing history on both devices.
            transfer(devices.phone, devices.pc, devices.pcStore.id, "pc")
        }
    }
}
