package application.phoneconnect

import application.phoneconnect.clipboard.MAX_CLIPBOARD_BYTES
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.desktopCertificate
import application.phoneconnect.connection.desktopTlsContext
import application.phoneconnect.connection.findPairingEndpoints
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.files.TransferDirection
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.fingerprint
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LanPairingTest {
    private class Devices(
        pcFiles: Boolean = true,
        phoneFiles: Boolean = true,
        pcClipboard: Boolean = true,
        phoneClipboard: Boolean = true,
        pcCopyReceivedClipboard: ((String) -> Unit)? = null,
        phoneCopyReceivedClipboard: ((String) -> Unit)? = null,
        private val beforeSave: () -> Unit = {},
    ) : AutoCloseable {
        val directory = Files.createTempDirectory("phone-connect-test").toFile()
        val pcStore = InstallationStore(File(directory, "pc"), DevicePlatform.Windows, "Test PC")
        val phoneStore = InstallationStore(File(directory, "phone"), DevicePlatform.Android, "Test phone")
        val certificate = desktopCertificate(pcStore)
        val pc = Controller(pcStore, desktopTlsContext(pcStore, certificate), fingerprint(certificate.encoded), 0,
            saveDownload = { file, name -> save(file, "pc-$name") }, fileTransferEnabled = pcFiles,
            clipboardEnabled = pcClipboard, copyReceivedClipboard = pcCopyReceivedClipboard)
        var phone = Controller(phoneStore, saveDownload = { file, name -> save(file, "phone-$name") },
            fileTransferEnabled = phoneFiles, clipboardEnabled = phoneClipboard,
            copyReceivedClipboard = phoneCopyReceivedClipboard)

        private fun save(file: File, name: String): String {
            beforeSave()
            file.copyTo(File(directory, name))
            return directory.path
        }

        fun invitation(): PairingPayload {
            var requested = pc.state.value.offer != null
            await {
                if (!requested) {
                    // Retry only while the listener starts. Reissuing an accepted request replaces its token.
                    pc.reportError("Preparing pairing code")
                    pc.createPairingCode("127.0.0.1")
                    requested = pc.state.value.message != "LAN listener is not ready"
                }
                pc.state.value.offer != null
            }
            return requireNotNull(pc.state.value.offer)
        }

        fun startPair(offer: PairingPayload = invitation()) {
            phone.scanPairingCode(offer.encode())
            assertNotNull(phone.state.value.scannedOffer)
            phone.confirmScannedDevice()
        }

        fun pair() {
            startPair()
            await { pc.state.value.incomingDevice != null }
            assertTrue(pcStore.trustedDevices().isEmpty(), "Scanning alone must not establish trust")
            pc.approveIncomingDevice(true)
            await { connected(pc) && connected(phone) }
        }

        override fun close() {
            phone.close()
            pc.close()
            // All test files live under this newly created temporary directory.
            directory.deleteRecursively()
        }
    }

    @Test
    fun clipboardTextTravelsBothWaysAndDismissKeepsNewerContent() {
        Devices().use { devices ->
            devices.pair()
            assertTrue(devices.phoneStore.id in devices.pc.state.value.clipboardPeers)
            assertTrue(devices.pcStore.id in devices.phone.state.value.clipboardPeers)
            val text = "  Hello 世界 👋🏽\r\nSecond line\twith spaces  "
            devices.pc.sendClipboard(devices.phoneStore.id, text)
            await { devices.phone.state.value.receivedClipboard?.text == text &&
                devices.pc.state.value.clipboardSending.isEmpty() }
            val first = requireNotNull(devices.phone.state.value.receivedClipboard)
            assertEquals(devices.pcStore.id, first.sender.id)
            assertEquals("Clipboard sent to Test phone.", devices.pc.state.value.message)
            assertEquals(null, devices.pc.state.value.receivedClipboard)
            devices.phone.dismissClipboard("stale")
            assertEquals(first, devices.phone.state.value.receivedClipboard)
            devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard\nनमस्ते")
            await { devices.pc.state.value.receivedClipboard?.text == "Phone clipboard\nनमस्ते" }
            devices.pc.sendClipboard(devices.phoneStore.id, "New clipboard")
            await { devices.phone.state.value.receivedClipboard?.text == "New clipboard" }
            devices.phone.dismissClipboard(first.id)
            assertEquals("New clipboard", devices.phone.state.value.receivedClipboard?.text)
            devices.phone.dismissClipboard(requireNotNull(devices.phone.state.value.receivedClipboard).id)
            assertEquals(null, devices.phone.state.value.receivedClipboard)
        }
    }

    @Test
    fun automaticClipboardCopyRunsOnceForNewReceiptsAndRespectsSavedPreference() {
        val pcCopies = java.util.concurrent.CopyOnWriteArrayList<String>()
        val phoneCopies = java.util.concurrent.CopyOnWriteArrayList<String>()
        Devices(pcCopyReceivedClipboard = { pcCopies.add(it) },
            phoneCopyReceivedClipboard = { phoneCopies.add(it) }).use { devices ->
            devices.pair()
            assertTrue(devices.pc.state.value.autoCopyClipboard)
            assertTrue(devices.pc.state.value.syncClipboardToPhone)
            devices.pc.setSyncClipboardToPhone(false)
            assertFalse(devices.pc.state.value.syncClipboardToPhone)
            assertFalse(InstallationStore(devices.pcStore.directory, DevicePlatform.Windows, "Ignored").syncClipboardToPhone())
            devices.pc.setSyncClipboardToPhone(true)
            assertTrue(devices.phone.state.value.autoCopyClipboard)
            val text = "Automatically ready to paste\n世界 👋"
            devices.pc.sendClipboard(devices.phoneStore.id, text)
            await { phoneCopies.size == 1 && devices.pc.state.value.clipboardSending.isEmpty() }
            assertEquals(listOf(text), phoneCopies.toList())
            assertTrue(pcCopies.isEmpty(), "Automatically copying a receipt must not echo it back")
            assertEquals(text, devices.phone.state.value.clipboardHistory.single().text)
            assertEquals("Clipboard from Test PC is ready to paste.", devices.phone.state.value.message)

            devices.phone.clearClipboardHistory()
            devices.phone.setAutoCopyClipboard(false)
            devices.phone.setAutoCopyClipboard(true)
            assertEquals(listOf(text), phoneCopies.toList(), "History and setting changes must not replay a receipt")
            devices.phone.sendClipboard(devices.pcStore.id, "Phone to PC")
            await { pcCopies.size == 1 && devices.phone.state.value.clipboardSending.isEmpty() }
            assertEquals(listOf("Phone to PC"), pcCopies.toList())

            devices.pc.setAutoCopyClipboard(false)
            devices.phone.sendClipboard(devices.pcStore.id, "History only")
            await { devices.pc.state.value.receivedClipboard?.text == "History only" &&
                devices.phone.state.value.clipboardSending.isEmpty() }
            assertEquals(listOf("Phone to PC"), pcCopies.toList())
            val restored = InstallationStore(devices.pcStore.directory, DevicePlatform.Windows, "Ignored")
            assertFalse(restored.autoCopyClipboard())
            devices.pc.setAutoCopyClipboard(true)
            assertEquals(listOf("Phone to PC"), pcCopies.toList())
            devices.phone.sendClipboard(devices.pcStore.id, "Enabled again")
            await { pcCopies.size == 2 }
            assertEquals(listOf("Phone to PC", "Enabled again"), pcCopies.toList())
        }
    }

    @Test
    fun automaticClipboardCopyFailureKeepsHistoryAndConnectionAvailable() {
        Devices(phoneCopyReceivedClipboard = { throw IllegalStateException("Clipboard busy") }).use { devices ->
            devices.pair()
            devices.pc.sendClipboard(devices.phoneStore.id, "Keep this in history")
            await { devices.pc.state.value.clipboardSending.isEmpty() &&
                devices.phone.state.value.message ==
                    "Received clipboard text. Automatic copy failed; use Copy in clipboard history." }
            assertEquals("Clipboard sent to Test phone.", devices.pc.state.value.message)
            assertEquals("Keep this in history", devices.phone.state.value.clipboardHistory.single().text)
            assertTrue(connected(devices.pc) && connected(devices.phone))
            devices.phone.setAutoCopyClipboard(false)
            devices.pc.sendClipboard(devices.phoneStore.id, "Still receiving")
            await { devices.phone.state.value.receivedClipboard?.text == "Still receiving" }
            assertEquals(2, devices.phone.state.value.clipboardHistory.size)
        }
    }

    @Test
    fun clipboardHistoryRetainsFiveNewestOnEachDeviceAndCanBeRemovedOrCleared() {
        Devices().use { devices ->
            devices.pair()
            for (number in 1..7) {
                devices.pc.sendClipboard(devices.phoneStore.id, "PC clipboard $number\n世界")
                devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard $number\nनमस्ते")
                await {
                    devices.phone.state.value.receivedClipboard?.text == "PC clipboard $number\n世界" &&
                        devices.pc.state.value.receivedClipboard?.text == "Phone clipboard $number\nनमस्ते" &&
                        devices.pc.state.value.clipboardSending.isEmpty() &&
                        devices.phone.state.value.clipboardSending.isEmpty()
                }
            }
            val phoneHistory = devices.phone.state.value.clipboardHistory
            val pcHistory = devices.pc.state.value.clipboardHistory
            assertEquals((7 downTo 3).map { "PC clipboard $it\n世界" }, phoneHistory.map { it.text })
            assertEquals((7 downTo 3).map { "Phone clipboard $it\nनमस्ते" }, pcHistory.map { it.text })
            assertTrue(phoneHistory.all { it.sender.id == devices.pcStore.id })
            assertTrue(pcHistory.all { it.sender.id == devices.phoneStore.id })

            devices.phone.dismissClipboard(phoneHistory[2].id)
            assertEquals(listOf(7, 6, 4, 3).map { "PC clipboard $it\n世界" },
                devices.phone.state.value.clipboardHistory.map { it.text })
            devices.phone.dismissClipboard("stale")
            assertEquals(4, devices.phone.state.value.clipboardHistory.size)
            devices.phone.clearClipboardHistory()
            assertTrue(devices.phone.state.value.clipboardHistory.isEmpty())
            assertEquals(null, devices.phone.state.value.receivedClipboard)
            assertEquals(pcHistory, devices.pc.state.value.clipboardHistory)

            devices.pc.sendClipboard(devices.phoneStore.id, "After clearing")
            await { devices.phone.state.value.receivedClipboard?.text == "After clearing" }
            assertEquals(1, devices.phone.state.value.clipboardHistory.size)
            devices.pc.clearClipboardHistory()
            assertTrue(devices.pc.state.value.clipboardHistory.isEmpty())
            assertEquals("After clearing", devices.phone.state.value.receivedClipboard?.text)
        }
    }

    @Test
    fun clipboardRejectsInvalidTextAndAcceptsMaximumPayload() {
        Devices().use { devices ->
            devices.pair()
            devices.pc.sendClipboard(devices.phoneStore.id, "")
            assertEquals("The clipboard contains no text.", devices.pc.state.value.message)
            devices.pc.sendClipboard(devices.phoneStore.id, "x".repeat(MAX_CLIPBOARD_BYTES + 1))
            assertEquals("Clipboard text must be at most 1 MiB.", devices.pc.state.value.message)
            devices.pc.sendClipboard(devices.phoneStore.id, "世".repeat(MAX_CLIPBOARD_BYTES / 3 + 1))
            assertEquals("Clipboard text must be at most 1 MiB.", devices.pc.state.value.message)
            devices.pc.sendClipboard(devices.phoneStore.id, "\uD800")
            assertEquals("Clipboard text contains unsupported characters.", devices.pc.state.value.message)
            assertEquals(null, devices.phone.state.value.receivedClipboard)
            assertTrue(devices.pc.state.value.clipboardSending.isEmpty())
            val maximum = "x".repeat(MAX_CLIPBOARD_BYTES)
            devices.pc.sendClipboard(devices.phoneStore.id, maximum)
            await { devices.phone.state.value.receivedClipboard?.text == maximum &&
                devices.pc.state.value.clipboardSending.isEmpty() }
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun clipboardCapabilitySurvivesReconnectAndClearsOnDisconnect() {
        Devices().use { devices ->
            devices.pair()
            devices.phone.disconnect(devices.pcStore.id)
            await { !connected(devices.phone) && !connected(devices.pc) &&
                devices.phone.state.value.clipboardPeers.isEmpty() && devices.pc.state.value.clipboardPeers.isEmpty() }
            devices.phone.connect(devices.pcStore.id)
            await { connected(devices.pc) && connected(devices.phone) &&
                devices.pcStore.id in devices.phone.state.value.clipboardPeers }
            devices.phone.sendClipboard(devices.pcStore.id, "After reconnect")
            await { devices.pc.state.value.receivedClipboard?.text == "After reconnect" }
            devices.pc.revoke(devices.phoneStore.id)
            await { devices.pc.state.value.clipboardPeers.isEmpty() && devices.phone.state.value.clipboardPeers.isEmpty() }
        }
    }

    @Test
    fun phaseTwoPeersKeepFileSharingAndShowClipboardUpdateMessage() {
        for (oldPc in listOf(true, false)) {
            Devices(pcClipboard = !oldPc, phoneClipboard = oldPc).use { devices ->
                devices.pair()
                assertTrue(devices.pc.state.value.clipboardPeers.isEmpty())
                assertTrue(devices.phone.state.value.clipboardPeers.isEmpty())
                val current = if (oldPc) devices.phone else devices.pc
                val peer = if (oldPc) devices.pcStore.id else devices.phoneStore.id
                current.sendClipboard(peer, "Unsupported")
                assertEquals("Update Phone Connect on both devices to share clipboard text.", current.state.value.message)
                assertEquals(null, devices.pc.state.value.receivedClipboard)
                assertEquals(null, devices.phone.state.value.receivedClipboard)
                devices.pc.sendFile(devices.phoneStore.id, "legacy.bin", 0) { ByteArray(0).inputStream() }
                await { devices.phone.state.value.incomingFiles.isNotEmpty() }
                devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
                await { devices.pc.state.value.message == "Sent legacy.bin." }
                assertTrue(connected(devices.pc) && connected(devices.phone))
            }
        }
    }

    @Test
    fun clipboardAndFileFramesCanShareTheConnection() {
        Devices().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024) { it.toByte() }
            devices.pc.sendFile(devices.phoneStore.id, "concurrent.bin", payload.size.toLong()) {
                object : java.io.ByteArrayInputStream(payload) {
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        Thread.sleep(15)
                        return super.read(buffer, offset, minOf(length, 16 * 1024))
                    }
                }
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
            await { devices.phone.state.value.transfers.single().bytesTransferred > 0 }
            devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard during file")
            devices.pc.sendClipboard(devices.phoneStore.id, "PC clipboard during file")
            await { devices.pc.state.value.receivedClipboard?.text == "Phone clipboard during file" &&
                devices.phone.state.value.receivedClipboard?.text == "PC clipboard during file" &&
                devices.pc.state.value.transfers.single().status == TransferStatus.Completed }
            assertTrue(payload.contentEquals(File(devices.directory, "phone-concurrent.bin").readBytes()))
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun oldPhoneStaysConnectedWhenPcTriesToSendFile() {
        Devices(phoneFiles = false).use { devices ->
            devices.pair()
            devices.pc.sendFile(devices.phoneStore.id, "test.txt", 0) { error("Must not open file") }
            assertEquals("Update Phone Connect on both devices to send files.", devices.pc.state.value.message)
            assertTrue(devices.phone.state.value.incomingFiles.isEmpty())
            devices.pc.rename("Still connected")
            await { devices.phone.state.value.trustedDevices.single().identity.name == "Still connected" }
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun newPhoneCanPairAndReconnectWithOldPcWithoutSendingFileCommands() {
        Devices(pcFiles = false).use { devices ->
            devices.pair()
            devices.phone.sendFile(devices.pcStore.id, "test.txt", 0) { error("Must not open file") }
            assertEquals("Update Phone Connect on both devices to send files.", devices.phone.state.value.message)
            devices.phone.disconnect(devices.pcStore.id)
            await { !connected(devices.pc) && !connected(devices.phone) }
            devices.phone.connect(devices.pcStore.id)
            await { connected(devices.pc) && connected(devices.phone) }
            devices.phone.rename("Still connected")
            await { devices.pc.state.value.trustedDevices.single().identity.name == "Still connected" }
        }
    }

    @Test
    fun idleConnectionAndPendingDownloadStayConnectedAcrossReadTimeoutWindow() {
        Devices().use { devices ->
            devices.pair()
            devices.pc.sendFile(devices.phoneStore.id, "waiting.bin", 0) { ByteArray(0).inputStream() }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            runBlocking {
                repeat(100) {
                    delay(200)
                    assertTrue(connected(devices.pc), "PC disconnected while waiting for consent")
                    assertTrue(connected(devices.phone), "Phone disconnected while waiting for consent")
                }
            }
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
            await { devices.pc.state.value.message == "Sent waiting.bin." }
        }
    }

    @Test
    fun progressShowsLiveBytesSpeedAndSavingBeforeCompletion() {
        val finishSaving = CountDownLatch(1)
        try {
            Devices(beforeSave = { check(finishSaving.await(10, TimeUnit.SECONDS)) }).use { devices ->
                devices.pair()
                val payload = ByteArray(2 * 1024 * 1024 + 13) { it.toByte() }
                devices.pc.sendFile(devices.phoneStore.id, "progress.bin", payload.size.toLong()) {
                    object : java.io.ByteArrayInputStream(payload) {
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            Thread.sleep(15)
                            return super.read(buffer, offset, minOf(length, 16 * 1024))
                        }
                    }
                }
                await { devices.phone.state.value.incomingFiles.isNotEmpty() }
                assertEquals(TransferStatus.Queued, devices.pc.state.value.transfers.single().status)
                assertEquals(0L, devices.phone.state.value.transfers.single().bytesTransferred)
                devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
                await {
                    listOf(devices.pc, devices.phone).all { controller ->
                        controller.state.value.transfers.single().let {
                            it.status == TransferStatus.InProgress && it.bytesTransferred in 1 until payload.size.toLong() &&
                                it.bytesPerSecond > 0 && it.remainingSeconds != null
                        }
                    }
                }
                assertEquals(TransferDirection.Sending, devices.pc.state.value.transfers.single().direction)
                assertEquals(TransferDirection.Receiving, devices.phone.state.value.transfers.single().direction)
                await { devices.pc.state.value.transfers.single().status == TransferStatus.Saving &&
                    devices.phone.state.value.transfers.single().status == TransferStatus.Saving }
                assertEquals(payload.size.toLong(), devices.phone.state.value.transfers.single().bytesTransferred)
                finishSaving.countDown()
                await { devices.pc.state.value.transfers.single().status == TransferStatus.Completed }
                assertEquals(TransferStatus.Completed, devices.phone.state.value.transfers.single().status)
                assertTrue(payload.contentEquals(File(devices.directory, "phone-progress.bin").readBytes()))
            }
        } finally {
            finishSaving.countDown()
        }
    }

    @Test
    fun savingWaitsForConfirmationBeyondSixtyFiveSeconds() {
        val finishSaving = CountDownLatch(1)
        try {
            Devices(beforeSave = { check(finishSaving.await(85, TimeUnit.SECONDS)) }).use { devices ->
                devices.pair()
                devices.pc.sendFile(devices.phoneStore.id, "saving.bin", 3) { byteArrayOf(1, 2, 3).inputStream() }
                await { devices.phone.state.value.incomingFiles.isNotEmpty() }
                devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
                await { devices.pc.state.value.transfers.single().status == TransferStatus.Saving }
                runBlocking {
                    repeat(66) {
                        delay(1000)
                        assertEquals(TransferStatus.Saving, devices.pc.state.value.transfers.single().status)
                        assertTrue(connected(devices.pc) && connected(devices.phone))
                    }
                }
                finishSaving.countDown()
                await { devices.pc.state.value.transfers.single().status == TransferStatus.Completed }
                assertTrue(byteArrayOf(1, 2, 3).contentEquals(
                    File(devices.directory, "phone-saving.bin").readBytes()))
            }
        } finally {
            finishSaving.countDown()
        }
    }

    @Test
    fun filesAboveTwoGiBCanStartStreamingInBothDirections() {
        for (sendFromPc in listOf(true, false)) {
            Devices().use { devices ->
                devices.pair()
                val sender = if (sendFromPc) devices.pc else devices.phone
                val receiver = if (sendFromPc) devices.phone else devices.pc
                val receiverStore = if (sendFromPc) devices.phoneStore else devices.pcStore
                val size = 5L * 1024 * 1024 * 1024 + 17
                val opened = java.util.concurrent.atomic.AtomicBoolean()
                sender.sendFile(receiverStore.id, "large.bin", size) {
                    opened.set(true)
                    // Generate a small prefix of a large stream without allocating the whole file.
                    object : java.io.InputStream() {
                        private var remaining = size
                        override fun read(): Int {
                            if (remaining == 0L) return -1
                            remaining--
                            return 0
                        }
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            if (length == 0) return 0
                            if (remaining == 0L) return -1
                            Thread.sleep(5)
                            val count = minOf(remaining, length.toLong()).toInt()
                            buffer.fill(0, offset, offset + count)
                            remaining -= count
                            return count
                        }
                    }
                }
                await { receiver.state.value.incomingFiles.isNotEmpty() }
                val offer = receiver.state.value.incomingFiles.single()
                assertEquals(size, offer.size)
                assertFalse(opened.get())
                receiver.approveIncomingFile(offer.id, true)
                await { receiver.state.value.transfers.single().bytesTransferred > 0 }
                val progress = receiver.state.value.transfers.single()
                assertEquals(size, progress.request.sizeBytes)
                assertTrue(progress.fraction > 0f && progress.fraction < 1f)
                receiver.cancelTransfer(progress.request.id)
                await { sender.state.value.message == "Cancelled large.bin." }
                await { receiverStore.directory.listFiles()!!.none { it.extension == "part" } }
                assertEquals(TransferStatus.Cancelled, receiver.state.value.transfers.single().status)
                assertTrue(connected(sender) && connected(receiver))
            }
        }
    }

    @Test
    fun largestLongFileSizeCanBeOfferedAndDeclinedWithoutOpeningSource() {
        Devices().use { devices ->
            devices.pair()
            val opened = java.util.concurrent.atomic.AtomicBoolean()
            devices.pc.sendFile(devices.phoneStore.id, "large.bin", Long.MAX_VALUE) {
                opened.set(true)
                ByteArray(0).inputStream()
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            assertEquals(Long.MAX_VALUE, devices.phone.state.value.incomingFiles.single().size)
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, false)
            await { devices.pc.state.value.message?.startsWith("Download declined") == true }
            assertFalse(opened.get())
            assertEquals(TransferStatus.Cancelled, devices.pc.state.value.transfers.single().status)
        }
    }

    @Test
    fun cancelPendingSendRemovesPromptWithoutOpeningSource() {
        Devices().use { devices ->
            devices.pair()
            val opened = java.util.concurrent.atomic.AtomicBoolean()
            devices.pc.sendFile(devices.phoneStore.id, "pending.bin", 5) {
                opened.set(true)
                byteArrayOf(1, 2, 3, 4, 5).inputStream()
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            devices.pc.cancelTransfer(devices.pc.state.value.transfers.single().request.id)
            await { devices.pc.state.value.message == "Cancelled pending.bin." &&
                devices.phone.state.value.incomingFiles.isEmpty() }
            assertFalse(opened.get())
            assertEquals(TransferStatus.Cancelled, devices.pc.state.value.transfers.single().status)
            assertEquals(TransferStatus.Cancelled, devices.phone.state.value.transfers.single().status)
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun cancelPendingDownloadDeclinesWithoutOpeningSource() {
        Devices().use { devices ->
            devices.pair()
            val opened = java.util.concurrent.atomic.AtomicBoolean()
            devices.phone.sendFile(devices.pcStore.id, "pending.bin", 5) {
                opened.set(true)
                byteArrayOf(1, 2, 3, 4, 5).inputStream()
            }
            await { devices.pc.state.value.incomingFiles.isNotEmpty() }
            devices.pc.cancelTransfer(devices.pc.state.value.transfers.single().request.id)
            await { devices.phone.state.value.transfers.single().status == TransferStatus.Cancelled }
            assertFalse(opened.get())
            assertTrue(devices.pc.state.value.incomingFiles.isEmpty())
            assertEquals(TransferStatus.Cancelled, devices.pc.state.value.transfers.single().status)
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun eitherDeviceCanCancelStreamingInBothDirectionsAndSendAgain() {
        for (sendFromPc in listOf(true, false)) {
            for (cancelFromReceiver in listOf(true, false)) {
                Devices().use { devices ->
                    devices.pair()
                    val sender = if (sendFromPc) devices.pc else devices.phone
                    val receiver = if (sendFromPc) devices.phone else devices.pc
                    val receiverStore = if (sendFromPc) devices.phoneStore else devices.pcStore
                    val payload = ByteArray(2 * 1024 * 1024)
                    sender.sendFile(receiverStore.id, "cancel.bin", payload.size.toLong()) {
                        object : java.io.ByteArrayInputStream(payload) {
                            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                                Thread.sleep(15)
                                return super.read(buffer, offset, minOf(length, 16 * 1024))
                            }
                        }
                    }
                    await { receiver.state.value.incomingFiles.isNotEmpty() }
                    receiver.approveIncomingFile(receiver.state.value.incomingFiles.single().id, true)
                    await { receiver.state.value.transfers.single().bytesTransferred > 0 }
                    val cancelling = if (cancelFromReceiver) receiver else sender
                    cancelling.cancelTransfer(cancelling.state.value.transfers.single().request.id)
                    await { sender.state.value.message == "Cancelled cancel.bin." &&
                        receiver.state.value.transfers.single().status == TransferStatus.Cancelled }
                    await { receiverStore.directory.listFiles()!!.none { it.extension == "part" } }
                    assertTrue(connected(sender) && connected(receiver))
                    assertTrue(receiver.state.value.transfers.single().bytesTransferred < payload.size)

                    sender.sendFile(receiverStore.id, "next.bin", 3) { byteArrayOf(1, 2, 3).inputStream() }
                    await { receiver.state.value.incomingFiles.isNotEmpty() }
                    receiver.approveIncomingFile(receiver.state.value.incomingFiles.single().id, true)
                    await { sender.state.value.message == "Sent next.bin." }
                    assertEquals(TransferStatus.Completed, receiver.state.value.transfers.last().status)
                }
            }
        }
    }

    @Test
    fun simultaneousCancellationLeavesConnectionUsable() {
        Devices().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024)
            devices.pc.sendFile(devices.phoneStore.id, "cancel.bin", payload.size.toLong()) {
                object : java.io.ByteArrayInputStream(payload) {
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        Thread.sleep(15)
                        return super.read(buffer, offset, minOf(length, 16 * 1024))
                    }
                }
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
            await { devices.phone.state.value.transfers.single().bytesTransferred > 0 }
            devices.phone.cancelTransfer(devices.phone.state.value.transfers.single().request.id)
            devices.pc.cancelTransfer(devices.pc.state.value.transfers.single().request.id)
            await { devices.pc.state.value.message == "Cancelled cancel.bin." &&
                devices.phone.state.value.transfers.single().status == TransferStatus.Cancelled }
            devices.pc.rename("Connection survived")
            await { devices.phone.state.value.trustedDevices.single().identity.name == "Connection survived" }
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun disconnectedTransferStopsProgressAndRemovesPartialDownload() {
        Devices().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024)
            devices.pc.sendFile(devices.phoneStore.id, "interrupted.bin", payload.size.toLong()) {
                object : java.io.ByteArrayInputStream(payload) {
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        Thread.sleep(15)
                        return super.read(buffer, offset, minOf(length, 16 * 1024))
                    }
                }
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
            await { devices.phone.state.value.transfers.single().bytesTransferred > 0 }
            devices.phone.disconnect(devices.pcStore.id)
            await { devices.pc.state.value.transfers.single().status == TransferStatus.Failed &&
                devices.phone.state.value.transfers.single().status == TransferStatus.Failed }
            await { devices.phoneStore.directory.listFiles()!!.none { it.extension == "part" } }
            assertTrue(devices.phone.state.value.transfers.single().bytesTransferred < payload.size)
            assertFalse(File(devices.directory, "phone-interrupted.bin").exists())
        }
    }

    @Test
    fun saveFailureShowsFailureAtBothEndsAndKeepsConnection() {
        Devices(beforeSave = { throw java.io.IOException("Test save failure") }).use { devices ->
            devices.pair()
            devices.phone.sendFile(devices.pcStore.id, "failure.bin", 3) { byteArrayOf(1, 2, 3).inputStream() }
            await { devices.pc.state.value.incomingFiles.isNotEmpty() }
            devices.pc.approveIncomingFile(devices.pc.state.value.incomingFiles.single().id, true)
            await { devices.pc.state.value.transfers.single().status == TransferStatus.Failed &&
                devices.phone.state.value.transfers.single().status == TransferStatus.Failed }
            assertTrue(connected(devices.pc) && connected(devices.phone))
            assertFalse(File(devices.directory, "pc-failure.bin").exists())
        }
    }

    @Test
    fun bulkTransferPreservesContentsInBothDirections() {
        Devices().use { devices ->
            devices.pair()
            val payload = ByteArray(32 * 1024 * 1024 + 17) { (it * 31).toByte() }
            fun transfer(sender: Controller, receiver: Controller, peer: String, prefix: String) {
                val started = System.nanoTime()
                sender.sendFile(peer, "bulk.bin", payload.size.toLong(), payload::inputStream)
                await { receiver.state.value.incomingFiles.isNotEmpty() }
                receiver.approveIncomingFile(receiver.state.value.incomingFiles.single().id, true)
                runBlocking {
                    withTimeout(60_000) {
                        while (sender.state.value.message != "Sent bulk.bin.") delay(10)
                    }
                }
                val elapsed = (System.nanoTime() - started) / 1_000_000_000.0
                println("Bulk transfer to $prefix completed at ${payload.size / elapsed / 1024 / 1024} MiB/s")
                assertTrue(payload.contentEquals(File(devices.directory, "$prefix-bulk.bin").readBytes()))
                val sent = sender.state.value.transfers.last()
                val received = receiver.state.value.transfers.last()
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

    @Test
    fun eachDirectionRequiresDownloadConsentBeforeStreaming() {
        Devices().use { devices ->
            devices.pair()
            val payload = ByteArray(150_000) { it.toByte() }
            val read = java.util.concurrent.atomic.AtomicBoolean()
            devices.pc.sendFile(devices.phoneStore.id, "test.bin", payload.size.toLong()) {
                object : java.io.ByteArrayInputStream(payload) {
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                        read.set(true)
                        return super.read(buffer, offset, length)
                    }
                }
            }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            val offer = devices.phone.state.value.incomingFiles.single()
            assertEquals("Test PC", offer.sender.name)
            assertEquals(payload.size.toLong(), offer.size)
            assertFalse(read.get())
            assertFalse(File(devices.directory, "phone-test.bin").exists())
            devices.phone.approveIncomingFile(offer.id, false)
            await { devices.pc.state.value.message?.startsWith("Download declined") == true }
            assertFalse(read.get())
            assertFalse(File(devices.directory, "phone-test.bin").exists())
            assertEquals(TransferStatus.Cancelled, devices.pc.state.value.transfers.single().status)
            assertEquals(TransferStatus.Cancelled, devices.phone.state.value.transfers.single().status)

            devices.phone.sendFile(devices.pcStore.id, "test.bin", payload.size.toLong(), payload::inputStream)
            await { devices.pc.state.value.incomingFiles.isNotEmpty() }
            val next = devices.pc.state.value.incomingFiles.single()
            assertEquals("Test phone", next.sender.name)
            devices.pc.approveIncomingFile(next.id, true)
            await { devices.phone.state.value.message == "Sent test.bin." }
            assertTrue(payload.contentEquals(File(devices.directory, "pc-test.bin").readBytes()))

            devices.pc.sendFile(devices.phoneStore.id, "empty.bin", 0) { ByteArray(0).inputStream() }
            await { devices.phone.state.value.incomingFiles.isNotEmpty() }
            devices.phone.approveIncomingFile(devices.phone.state.value.incomingFiles.single().id, true)
            await { devices.pc.state.value.message == "Sent empty.bin." }
            assertTrue(File(devices.directory, "phone-empty.bin").isFile)
            assertEquals(0L, File(devices.directory, "phone-empty.bin").length())
            assertEquals(1f, devices.phone.state.value.transfers.last().fraction)
            assertTrue(connected(devices.pc) && connected(devices.phone))
        }
    }

    @Test
    fun manualCodeFindsPcAndUsesTheSameSingleUseInvitationAsQr() {
        Devices().use { devices ->
            val offer = devices.invitation()
            val code = requireNotNull(devices.pc.state.value.manualCode)
            val endpoints = findPairingEndpoints(offer.endpoint.port, listOf(InetAddress.getLoopbackAddress()))
            assertTrue(endpoints.contains(offer.endpoint), "An active invitation is discoverable via UDP")

            devices.phone.close()
            devices.phone = Controller(devices.phoneStore, listenPort = offer.endpoint.port)
            val wrong = if (code.startsWith('0')) "1" else "0"
            devices.phone.findPcByCode(wrong + code.drop(1), offer.endpoint.host)
            await { !devices.phone.state.value.findingPc }
            assertEquals(null, devices.phone.state.value.scannedOffer)
            assertEquals(null, devices.pc.state.value.incomingDevice)

            devices.phone.findPcByCode(code.lowercase().chunked(4).joinToString("-"), offer.endpoint.host)
            await { !devices.phone.state.value.findingPc }
            assertEquals(offer, devices.phone.state.value.scannedOffer)
            assertEquals(null, devices.pc.state.value.incomingDevice, "Lookup alone must not start pairing")
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            devices.phone.confirmScannedDevice()
            await { devices.pc.state.value.incomingDevice != null }
            assertEquals(null, devices.pc.state.value.manualCode)
            assertEquals(null, devices.pc.state.value.offer)
            devices.pc.approveIncomingDevice(true)
            await { connected(devices.phone) && connected(devices.pc) }

            devices.phone.disconnect(devices.pcStore.id)
            await { !connected(devices.pc) }
            devices.startPair(offer)
            await { !devices.phone.state.value.busy }
            assertFalse(connected(devices.phone))
            assertEquals(null, devices.pc.state.value.incomingDevice)
        }
    }

    @Test
    fun confirmedPairingPersistsAndReconnectsWithNameUpdates() {
        Devices().use { devices ->
            devices.pair()
            val pcId = devices.pcStore.id
            devices.pc.rename("Renamed PC")
            devices.phone.rename("Renamed phone")
            await { devices.phone.state.value.trustedDevices.single().identity.name == "Renamed PC" &&
                devices.pc.state.value.trustedDevices.single().identity.name == "Renamed phone" }
            devices.phone.setTheme(ThemePreference.Dark)
            devices.phone.disconnect(pcId)
            await { !connected(devices.pc) }
            devices.phone.close()
            val restored = InstallationStore(File(devices.directory, "phone"), DevicePlatform.Android, "Ignored")
            assertEquals(devices.phoneStore.id, restored.id)
            assertEquals(ThemePreference.Dark, restored.theme())
            assertEquals(devices.phoneStore.keys.public, restored.keys.public)
            devices.phone = Controller(restored)
            devices.phone.connect(pcId)
            await { connected(devices.pc) && connected(devices.phone) }
            assertEquals(null, devices.pc.state.value.incomingDevice, "Reconnect does not prompt for pairing")
        }
    }

    @Test
    fun pcRejectionDoesNotSaveTrustAndConsumesInvitation() {
        Devices().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer)
            await { devices.pc.state.value.incomingDevice != null }
            devices.pc.approveIncomingDevice(false)
            await { !devices.phone.state.value.busy }
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            devices.startPair(offer)
            await { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            assertFalse(connected(devices.phone))
        }
    }

    @Test
    fun incorrectCertificatePinAndTokenAreRejected() {
        Devices().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer.copy(certificateFingerprint = "0".repeat(64)))
            await { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            devices.startPair(offer.copy(token = "0".repeat(64)))
            await { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
        }
    }

    @Test
    fun successfulInvitationCannotBeReplayed() {
        Devices().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer)
            await { devices.pc.state.value.incomingDevice != null }
            devices.pc.approveIncomingDevice(true)
            await { connected(devices.phone) }
            devices.phone.disconnect(devices.pcStore.id)
            await { !connected(devices.pc) }
            await { !connected(devices.phone) && !devices.phone.state.value.busy }
            devices.startPair(offer)
            await { !devices.phone.state.value.busy }
            assertFalse(connected(devices.phone))
            assertEquals(null, devices.pc.state.value.incomingDevice)
        }
    }

    @Test
    fun revokingOnPcClosesChannelRemovesRemoteTrustAndDeniesReconnect() {
        Devices().use { devices ->
            devices.pair()
            val saved = devices.phoneStore.trustedDevices().single()
            devices.pc.revoke(devices.phoneStore.id)
            await { devices.pcStore.trustedDevices().isEmpty() && devices.phoneStore.trustedDevices().isEmpty() }
            await { !connected(devices.phone) && !connected(devices.pc) }
            // A stale client trust record must never restore trust on the PC.
            devices.phoneStore.saveTrust(saved)
            devices.phone.connect(devices.pcStore.id)
            await { !devices.phone.state.value.busy }
            assertFalse(connected(devices.phone))
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
        }
    }

    @Test
    fun phoneClosedDuringPcRevocationShowsPairAgainOnNextConnect() {
        Devices().use { devices ->
            devices.pair()
            devices.phone.close()
            await { !connected(devices.pc) }
            devices.pc.revoke(devices.phoneStore.id)
            await { devices.pc.state.value.trustedDevices.isEmpty() }
            assertTrue(devices.phoneStore.trustedDevices().isNotEmpty())

            devices.phone = Controller(devices.phoneStore)
            devices.phone.connect(devices.pcStore.id)
            await { !devices.phone.state.value.busy }
            assertEquals(devices.pcStore.identity(), devices.phone.state.value.pairAgainDevice)
            assertTrue(devices.phone.state.value.trustedDevices.isEmpty())
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            assertEquals(null, devices.pc.state.value.incomingDevice)

            devices.phone.dismissPairAgain()
            assertEquals(null, devices.phone.state.value.pairAgainDevice)
            devices.pair()
        }
    }

    @Test
    fun offlinePcDoesNotClearSavedPairingOrPromptToPairAgain() {
        Devices().use { devices ->
            devices.pair()
            val saved = devices.phoneStore.trustedDevices().single()
            devices.pc.close()
            await { !connected(devices.phone) }
            devices.phone.connect(devices.pcStore.id)
            await { !devices.phone.state.value.busy }
            assertEquals(listOf(saved), devices.phone.state.value.trustedDevices)
            assertEquals(null, devices.phone.state.value.pairAgainDevice)
        }
    }

    @Test
    fun revokingOnPhoneAlsoRemovesPcTrust() {
        Devices().use { devices ->
            devices.pair()
            devices.phone.revoke(devices.pcStore.id)
            await { devices.phoneStore.trustedDevices().isEmpty() && devices.pcStore.trustedDevices().isEmpty() }
            await { !connected(devices.pc) }
        }
    }

    @Test
    fun differentPrivateKeyCannotReconnectAsTrustedDevice() {
        Devices().use { devices ->
            devices.pair()
            val trust = devices.phoneStore.trustedDevices().single()
            devices.phone.close()
            await { !connected(devices.pc) }
            val impostor = InstallationStore(File(devices.directory, "impostor"), DevicePlatform.Android, "Test phone")
            impostor.saveTrust(trust)
            val identityFile = File(impostor.directory, "identity.properties")
            val identity = java.util.Properties().apply { identityFile.inputStream().use(::load) }
            identity.setProperty("id", devices.phoneStore.id)
            identityFile.outputStream().use { identity.store(it, "Spoofed public identity for negative test") }
            devices.phone = Controller(InstallationStore(impostor.directory, DevicePlatform.Android, "Ignored"))
            devices.phone.connect(devices.pcStore.id)
            await { !devices.phone.state.value.busy }
            assertFalse(connected(devices.phone))
        }
    }

    @Test
    fun qrModulesDecodeToTheExactPairingPayload() {
        Devices().use { devices ->
            val text = devices.invitation().encode()
            val qr = application.phoneconnect.pairing.pairingQrCode(text)
            val scale = 5
            val pixels = IntArray(qr.size * qr.size * scale * scale) { index ->
                val x = index % (qr.size * scale) / scale
                val y = index / (qr.size * scale) / scale
                if (qr.darkModules[y * qr.size + x]) 0xff000000.toInt() else 0xffffffff.toInt()
            }
            val source = com.google.zxing.RGBLuminanceSource(qr.size * scale, qr.size * scale, pixels)
            val bitmap = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
            // This raster is an aligned QR image with no camera distortion or surrounding scene.
            val hints = mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true)
            assertEquals(text, com.google.zxing.qrcode.QRCodeReader().decode(bitmap, hints).text)
        }
    }

    companion object {
        private fun connected(controller: Controller) = controller.state.value.connections.any { it.status == ConnectionStatus.Connected }
        private fun await(condition: () -> Boolean) = runBlocking {
            withTimeout(12_000) { while (!condition()) delay(20) }
        }
    }
}
