package application.phoneconnect.connection.files

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyTransfer
import application.phoneconnect.files.SelectedFile
import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FileConsentTest {
    @Test
    fun largestLongFileSizeCanBeOfferedAndDeclinedWithoutOpeningSource() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val opened =
                java.util.concurrent.atomic
                    .AtomicBoolean()
            devices.pc.sendFile(devices.phoneStore.id, "large.bin", Long.MAX_VALUE) {
                opened.set(true)
                ByteArray(0).inputStream()
            }
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            assertEquals(
                Long.MAX_VALUE,
                devices.phone.state.value.incomingFiles
                    .single()
                    .size,
            )
            devices.phone.answerFileOffer(approve = false)
            awaitCondition {
                devices.pc.state.value.message
                    ?.startsWith("Download declined") == true
            }
            assertFalse(opened.get())
            assertEquals(
                TransferStatus.Cancelled,
                devices.pc.onlyTransfer.status,
            )
        }
    }

    @Test
    fun cancelPendingSendRemovesPromptWithoutOpeningSource() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val opened =
                java.util.concurrent.atomic
                    .AtomicBoolean()
            devices.pc.sendFile(devices.phoneStore.id, "pending.bin", 5) {
                opened.set(true)
                byteArrayOf(1, 2, 3, 4, 5).inputStream()
            }
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            devices.pc.cancelTransfer(
                devices.pc.onlyTransfer.request.id,
            )
            awaitCondition {
                devices.pc.state.value.message == "Cancelled pending.bin." &&
                    devices.phone.state.value.incomingFiles
                        .isEmpty()
            }
            assertFalse(opened.get())
            assertEquals(
                TransferStatus.Cancelled,
                devices.pc.onlyTransfer.status,
            )
            assertEquals(
                TransferStatus.Cancelled,
                devices.phone.onlyTransfer.status,
            )
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }

    @Test
    fun cancelPendingDownloadDeclinesWithoutOpeningSource() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val opened =
                java.util.concurrent.atomic
                    .AtomicBoolean()
            devices.phone.sendFile(devices.pcStore.id, "pending.bin", 5) {
                opened.set(true)
                byteArrayOf(1, 2, 3, 4, 5).inputStream()
            }
            awaitCondition {
                devices.pc.state.value.incomingFiles
                    .isNotEmpty()
            }
            devices.pc.cancelTransfer(
                devices.pc.onlyTransfer.request.id,
            )
            awaitCondition {
                devices.phone.onlyTransfer.status == TransferStatus.Cancelled
            }
            assertFalse(opened.get())
            assertTrue(
                devices.pc.state.value.incomingFiles
                    .isEmpty(),
            )
            assertEquals(
                TransferStatus.Cancelled,
                devices.pc.onlyTransfer.status,
            )
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }

    @Test
    fun eachDirectionRequiresDownloadConsentBeforeStreaming() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val payload = ByteArray(150_000) { it.toByte() }
            val read =
                java.util.concurrent.atomic
                    .AtomicBoolean()

            fun openSource(): java.io.InputStream {
                return object : java.io.ByteArrayInputStream(payload) {
                    override fun read(
                        buffer: ByteArray,
                        offset: Int,
                        length: Int,
                    ): Int {
                        read.set(true)
                        return super.read(buffer, offset, length)
                    }
                }
            }
            devices.pc.sendFile(devices.phoneStore.id, "test.bin", payload.size.toLong(), ::openSource)
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            val offer =
                devices.phone.state.value.incomingFiles
                    .single()
            assertEquals("Test PC", offer.sender.name)
            assertEquals(payload.size.toLong(), offer.size)
            assertFalse(read.get())
            assertFalse(File(devices.directory, "phone-test.bin").exists())
            devices.phone.approveIncomingFile(offer.id, false)
            awaitCondition {
                devices.pc.state.value.message
                    ?.startsWith("Download declined") == true
            }
            assertFalse(read.get())
            assertFalse(File(devices.directory, "phone-test.bin").exists())
            assertEquals(
                TransferStatus.Cancelled,
                devices.pc.onlyTransfer.status,
            )
            assertEquals(
                TransferStatus.Cancelled,
                devices.phone.onlyTransfer.status,
            )

            verifyAcceptedAndEmptyDownloads(devices, payload)
        }
    }

    private fun verifyAcceptedAndEmptyDownloads(
        devices: ConnectionFixture,
        payload: ByteArray,
    ) {
        devices.phone.sendFile(
            devices.pcStore.id,
            "test.bin",
            payload.size.toLong(),
            payload::inputStream,
        )
        awaitCondition {
            devices.pc.state.value.incomingFiles
                .isNotEmpty()
        }
        val next =
            devices.pc.state.value.incomingFiles
                .single()
        assertEquals("Test phone", next.sender.name)
        devices.pc.approveIncomingFile(next.id, true)
        awaitCondition { devices.phone.state.value.message == "Sent test.bin." }
        assertTrue(payload.contentEquals(File(devices.directory, "pc-test.bin").readBytes()))

        devices.pc.sendFile(
            devices.phoneStore.id,
            "empty.bin",
            0,
        ) { ByteArray(0).inputStream() }
        awaitCondition {
            devices.phone.state.value.incomingFiles
                .isNotEmpty()
        }
        devices.phone.answerFileOffer(approve = true)
        awaitCondition { devices.pc.state.value.message == "Sent empty.bin." }
        assertTrue(File(devices.directory, "phone-empty.bin").isFile)
        assertEquals(0L, File(devices.directory, "phone-empty.bin").length())
        assertEquals(
            1f,
            devices.phone.state.value.transfers
                .last()
                .fraction,
        )
        assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
    }

    @Test
    fun selectedFilesShareOneApprovalAndTheNextBatchNeedsNewConsent() =
        runBlocking {
            ConnectionFixture().use { devices ->
                devices.pair()

                suspend fun sendBatch(
                    sender: Controller,
                    receiver: Controller,
                    peer: String,
                    prefix: String,
                ) {
                    withTimeout(15_000) {
                        val opened = AtomicInteger()
                        val selected =
                            List(3) { index ->
                                SelectedFile("batch-$index.bin", 1) {
                                    opened.incrementAndGet()
                                    byteArrayOf(index.toByte()).inputStream()
                                }
                            }
                        val sending = assertNotNull(sender.sendFiles(peer, selected))
                        while (receiver.state.value.incomingFiles
                                .isEmpty()
                        ) {
                            delay(10)
                        }
                        val offer =
                            receiver.state.value.incomingFiles
                                .single()
                        assertEquals(selected.map { it.name }, offer.files.map { it.name })
                        assertEquals(3L, offer.files.sumOf { it.size })
                        assertEquals(0, opened.get())
                        receiver.approveIncomingFile(offer.id, true)
                        sending.join()
                        assertEquals(3, opened.get())
                        assertTrue(
                            receiver.state.value.incomingFiles
                                .isEmpty(),
                        )
                        repeat(3) { index ->
                            assertContentEquals(
                                byteArrayOf(index.toByte()),
                                File(devices.directory, "$prefix-batch-$index.bin").readBytes(),
                            )
                        }
                        val declined = assertNotNull(sender.sendFiles(peer, selected))
                        while (receiver.state.value.incomingFiles
                                .isEmpty()
                        ) {
                            delay(10)
                        }
                        receiver.answerFileOffer(approve = false)
                        declined.join()
                        assertEquals(3, opened.get())
                    }
                }
                sendBatch(devices.pc, devices.phone, devices.phoneStore.id, "phone")
                sendBatch(devices.phone, devices.pc, devices.pcStore.id, "pc")
            }
        }
}
