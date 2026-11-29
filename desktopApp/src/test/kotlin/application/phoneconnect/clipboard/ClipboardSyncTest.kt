package application.phoneconnect.clipboard

import application.phoneconnect.model.AppState
import application.phoneconnect.model.ConnectionState
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.TrustedDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipboardSyncTest {
    private val pc =
        DeviceIdentity("00000000-0000-0000-0000-000000000001", "PC", DevicePlatform.Windows)
    private val phone =
        DeviceIdentity("00000000-0000-0000-0000-000000000002", "Phone", DevicePlatform.Android)
    private val secondPhone =
        DeviceIdentity(
            "00000000-0000-0000-0000-000000000003",
            "Second phone",
            DevicePlatform.Android,
        )
    private val otherPc =
        DeviceIdentity("00000000-0000-0000-0000-000000000004", "Other PC", DevicePlatform.Windows)

    private fun connected(vararg peers: DeviceIdentity) =
        AppState(
            pc,
            trustedDevices = peers.map { TrustedDevice(it, "test key", null, null, 0) },
            connections = peers.map { ConnectionState(it.id, ConnectionStatus.Connected) },
            clipboardPeers = peers.map { it.id }.toSet(),
        )

    private class Source : ClipboardChangeSource {
        var value = ClipboardSnapshot(1, "Existing clipboard")
        var busy = false
        var sequenceReads = 0
        var contentReads = 0

        override fun sequence(): Long {
            sequenceReads++
            return value.sequence
        }

        override fun snapshot(): ClipboardSnapshot {
            contentReads++
            check(!busy) { "Clipboard busy" }
            return value
        }

        fun copy(
            text: String?,
            own: Boolean = false,
        ) {
            value = ClipboardSnapshot(value.sequence + 1, text, own)
        }
    }

    @Test
    fun onlyNewCopiesAreSentOnceWithUnicodeAndWhitespaceIntact() {
        val source = Source()
        val sent = mutableListOf<Pair<String, String>>()
        val pump =
            ClipboardSyncPump(source, { peer, text -> sent.add(peer to text) }, { error(it) })
        val state = connected(phone)
        pump.poll(state)
        assertEquals(
            0,
            source.contentReads,
            "Connecting must not read or send an existing clipboard",
        )
        val text = "  Copy World 👋\r\nLine two\t "
        source.copy(text)
        pump.poll(state)
        pump.poll(state)
        assertEquals(listOf(phone.id to text), sent)
        assertEquals(1, source.contentReads)
        source.copy(text)
        pump.poll(state)
        assertEquals(
            listOf(phone.id to text, phone.id to text),
            sent,
            "A new copy of the same text is a new action",
        )
    }

    @Test
    fun disabledDisconnectedAndAndroidSourcesNeverReadClipboardAndReenableStartsFresh() {
        val source = Source()
        val sent = mutableListOf<String>()
        val pump = ClipboardSyncPump(source, { _, text -> sent.add(text) }, { error(it) })
        val state = connected(phone)
        pump.poll(state.copy(syncClipboardToPhone = false))
        pump.poll(state.copy(connections = emptyList()))
        pump.poll(state.copy(clipboardPeers = emptySet()))
        pump.poll(state.copy(device = phone))
        assertEquals(0, source.sequenceReads)
        assertEquals(0, source.contentReads)
        pump.poll(state)
        source.copy("Queued before disable")
        pump.poll(state.copy(clipboardSending = setOf(phone.id)))
        pump.poll(state.copy(syncClipboardToPhone = false))
        source.copy("Copied while disabled")
        pump.poll(state)
        assertTrue(sent.isEmpty())
        source.copy("After enabling")
        pump.poll(state)
        assertEquals(listOf("After enabling"), sent)
        pump.poll(state.copy(connections = emptyList()))
        source.copy("Offline clipboard")
        pump.poll(state)
        assertEquals(listOf("After enabling"), sent)
    }

    @Test
    fun busyTransfersKeepOnlyLatestCopyAndRetryWhenSendIsNotAccepted() {
        val source = Source()
        val sent = mutableListOf<String>()
        var accept = false
        val pump =
            ClipboardSyncPump(
                source,
                { _, text -> if (accept) sent.add(text) else false },
                { error(it) },
            )
        val state = connected(phone)
        pump.poll(state)
        source.copy("Older")
        pump.poll(state.copy(clipboardSending = setOf(phone.id)))
        source.copy("Latest")
        pump.poll(state.copy(clipboardSending = setOf(phone.id)))
        pump.poll(state)
        assertTrue(sent.isEmpty())
        accept = true
        pump.poll(state)
        pump.poll(state)
        assertEquals(listOf("Latest"), sent)
    }

    @Test
    fun appOwnedClipboardAndNonTextCopiesAreNotReflectedBack() {
        val source = Source()
        val sent = mutableListOf<String>()
        val pump = ClipboardSyncPump(source, { _, text -> sent.add(text) }, { error(it) })
        val state = connected(phone)
        pump.poll(state)
        source.copy("Received from phone", own = true)
        pump.poll(state)
        source.copy("Pending text")
        pump.poll(state.copy(clipboardSending = setOf(phone.id)))
        source.copy(null)
        pump.poll(state)
        source.copy("")
        pump.poll(state)
        assertTrue(sent.isEmpty())
        source.copy("Received from phone")
        pump.poll(state)
        assertEquals(
            listOf("Received from phone"),
            sent,
            "Copying that text in another app should sync normally",
        )
    }

    @Test
    fun eachCapableTrustedPhoneGetsOneCopyAndNewConnectionsDoNotGetQueuedText() {
        val source = Source()
        val sent = mutableListOf<Pair<String, String>>()
        val pump =
            ClipboardSyncPump(source, { peer, text -> sent.add(peer to text) }, { error(it) })
        val state =
            connected(phone, secondPhone, otherPc).copy(
                clipboardPeers =
                    setOf(
                        phone.id,
                        secondPhone.id,
                        otherPc.id,
                        "untrusted",
                    ),
            )
        pump.poll(state)
        source.copy("For connected phones")
        pump.poll(state.copy(clipboardSending = setOf(secondPhone.id)))
        assertEquals(listOf(phone.id to "For connected phones"), sent)
        pump.poll(state)
        assertEquals(listOf(phone.id, secondPhone.id), sent.map { it.first })
        source.copy("For original phone only")
        pump.poll(connected(phone).copy(clipboardSending = setOf(phone.id)))
        pump.poll(state)
        assertEquals(
            listOf(
                phone.id to "For connected phones",
                secondPhone.id to "For connected phones",
                phone.id to "For original phone only",
            ),
            sent,
        )
        source.copy("Drop on disconnect")
        pump.poll(state.copy(clipboardSending = setOf(phone.id, secondPhone.id)))
        pump.poll(connected(secondPhone).copy(clipboardSending = setOf(secondPhone.id)))
        pump.poll(state)
        assertEquals(secondPhone.id to "Drop on disconnect", sent.last())
        assertEquals(4, sent.size)
    }

    @Test
    fun busyClipboardRetriesLatestSnapshotWithoutSendingStaleText() {
        val source = Source()
        val sent = mutableListOf<String>()
        val pump = ClipboardSyncPump(source, { _, text -> sent.add(text) }, { error(it) })
        val state = connected(phone)
        pump.poll(state)
        source.copy("Stale")
        pump.poll(state.copy(clipboardSending = setOf(phone.id)))
        source.copy("Still writing")
        source.busy = true
        pump.poll(state)
        assertTrue(sent.isEmpty())
        source.copy("Finished writing")
        source.busy = false
        pump.poll(state)
        assertEquals(listOf("Finished writing"), sent)
    }

    @Test
    fun invalidTextIsSkippedOnceAndLaterValidCopyStillSyncs() {
        val source = Source()
        val sent = mutableListOf<String>()
        val messages = mutableListOf<String>()
        val pump = ClipboardSyncPump(source, { _, text -> sent.add(text) }, { messages.add(it) })
        val state = connected(phone)
        pump.poll(state)
        for (text in listOf(
            "x".repeat(MAX_CLIPBOARD_BYTES + 1),
            "世".repeat(MAX_CLIPBOARD_BYTES / 3 + 1),
            "\uD800",
        )) {
            source.copy(text)
            pump.poll(state)
            pump.poll(state)
        }
        assertEquals(3, messages.size)
        assertTrue(sent.isEmpty())
        source.copy("Normal text")
        pump.poll(state)
        assertEquals(listOf("Normal text"), sent)
    }

    @Test
    fun cancellationWhileReadingIsNotSuppressed() {
        var sequence = 1L
        val source =
            object : ClipboardChangeSource {
                override fun sequence(): Long = sequence

                override fun snapshot(): ClipboardSnapshot = throw kotlinx.coroutines.CancellationException("Stopped")
            }
        val pump = ClipboardSyncPump(source, { _, _ -> error("Must not send") }, { error(it) })
        pump.poll(connected(phone))
        sequence++
        assertFailsWith<kotlinx.coroutines.CancellationException> { pump.poll(connected(phone)) }
    }

    @Test
    fun windowsNativeCounterAndOwnershipAreAvailableWithoutReadingContent() {
        if (com.sun.jna.Platform
                .isWindows()
        ) {
            val source = WindowsClipboardSource()
            assertTrue(source.sequence() >= 0)
            assertFalse(
                source.isOwnedByPhoneConnect(),
                "This test process has never written to the clipboard",
            )
        }
    }
}
