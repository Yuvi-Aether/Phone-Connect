package application.phoneconnect.connection.clipboard

import application.phoneconnect.clipboard.MAX_CLIPBOARD_BYTES
import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClipboardConnectionTest {
    @Test
    fun clipboardTextTravelsBothWaysAndDismissKeepsNewerContent() {
        ConnectionFixture().use { devices ->
            devices.pair()
            assertTrue(devices.phoneStore.id in devices.pc.state.value.clipboardPeers)
            assertTrue(devices.pcStore.id in devices.phone.state.value.clipboardPeers)
            val text = "  Hello 世界 👋🏽\r\nSecond line\twith spaces  "
            devices.pc.sendClipboard(devices.phoneStore.id, text)
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == text &&
                    devices.pc.state.value.clipboardSending
                        .isEmpty()
            }
            val first = requireNotNull(devices.phone.state.value.receivedClipboard)
            assertEquals(devices.pcStore.id, first.sender.id)
            assertEquals("Clipboard sent to Test phone.", devices.pc.state.value.message)
            assertEquals(null, devices.pc.state.value.receivedClipboard)
            devices.phone.dismissClipboard("stale")
            assertEquals(first, devices.phone.state.value.receivedClipboard)
            devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard\nनमस्ते")
            awaitCondition {
                devices.pc.state.value.receivedClipboard
                    ?.text == "Phone clipboard\nनमस्ते"
            }
            devices.pc.sendClipboard(devices.phoneStore.id, "New clipboard")
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == "New clipboard"
            }
            devices.phone.dismissClipboard(first.id)
            assertEquals(
                "New clipboard",
                devices.phone.state.value.receivedClipboard
                    ?.text,
            )
            devices.phone.dismissClipboard(requireNotNull(devices.phone.state.value.receivedClipboard).id)
            assertEquals(null, devices.phone.state.value.receivedClipboard)
        }
    }

    @Test
    fun automaticClipboardCopyRunsOnceForNewReceiptsAndRespectsSavedPreference() {
        val pcCopies = java.util.concurrent.CopyOnWriteArrayList<String>()
        val phoneCopies = java.util.concurrent.CopyOnWriteArrayList<String>()
        ConnectionFixture(
            pcCopyReceivedClipboard = { pcCopies.add(it) },
            phoneCopyReceivedClipboard = { phoneCopies.add(it) },
        ).use { devices ->
            devices.pair()
            verifyClipboardPreferencesPersist(devices)
            assertTrue(devices.phone.state.value.autoCopyClipboard)
            val text = "Automatically ready to paste\n世界 👋"
            devices.pc.sendClipboard(devices.phoneStore.id, text)
            awaitCondition {
                phoneCopies.size == 1 &&
                    devices.pc.state.value.clipboardSending
                        .isEmpty()
            }
            assertEquals(listOf(text), phoneCopies.toList())
            assertTrue(pcCopies.isEmpty(), "Automatically copying a receipt must not echo it back")
            assertEquals(
                text,
                devices.phone.state.value.clipboardHistory
                    .single()
                    .text,
            )
            assertEquals(
                "Clipboard from Test PC is ready to paste.",
                devices.phone.state.value.message,
            )

            verifyClipboardPreferenceChanges(devices, pcCopies, phoneCopies, text)
        }
    }

    private fun verifyClipboardPreferencesPersist(devices: ConnectionFixture) {
        assertTrue(devices.pc.state.value.autoCopyClipboard)
        assertTrue(devices.pc.state.value.syncClipboardToPhone)
        devices.pc.setSyncClipboardToPhone(false)
        awaitCondition { devices.pc.state.value.syncClipboardToPhone == false }
        assertFalse(devices.pc.state.value.syncClipboardToPhone)
        assertFalse(
            InstallationStore(
                devices.pcStore.directory,
                DevicePlatform.Windows,
                "Ignored",
            ).syncClipboardToPhone,
        )
        devices.pc.setSyncClipboardToPhone(true)
        awaitCondition { devices.pc.state.value.syncClipboardToPhone == true }
    }

    private fun verifyClipboardPreferenceChanges(
        devices: ConnectionFixture,
        pcCopies: List<String>,
        phoneCopies: List<String>,
        text: String,
    ) {
        devices.phone.clearClipboardHistory()
        devices.phone.setAutoCopyClipboard(false)
        awaitCondition { devices.phone.state.value.autoCopyClipboard == false }
        devices.phone.setAutoCopyClipboard(true)
        awaitCondition { devices.phone.state.value.autoCopyClipboard == true }
        assertEquals(
            listOf(text),
            phoneCopies.toList(),
            "History and setting changes must not replay a receipt",
        )
        devices.phone.sendClipboard(devices.pcStore.id, "Phone to PC")
        awaitCondition {
            pcCopies.size == 1 &&
                devices.phone.state.value.clipboardSending
                    .isEmpty()
        }
        assertEquals(listOf("Phone to PC"), pcCopies.toList())

        devices.pc.setAutoCopyClipboard(false)
        awaitCondition { devices.pc.state.value.autoCopyClipboard == false }
        devices.phone.sendClipboard(devices.pcStore.id, "History only")
        awaitCondition {
            devices.pc.state.value.receivedClipboard
                ?.text == "History only" &&
                devices.phone.state.value.clipboardSending
                    .isEmpty()
        }
        assertEquals(listOf("Phone to PC"), pcCopies.toList())
        val restored =
            InstallationStore(devices.pcStore.directory, DevicePlatform.Windows, "Ignored")
        assertFalse(restored.autoCopyClipboard)
        devices.pc.setAutoCopyClipboard(true)
        awaitCondition { devices.pc.state.value.autoCopyClipboard == true }
        assertEquals(listOf("Phone to PC"), pcCopies.toList())
        devices.phone.sendClipboard(devices.pcStore.id, "Enabled again")
        awaitCondition { pcCopies.size == 2 }
        assertEquals(listOf("Phone to PC", "Enabled again"), pcCopies.toList())
    }

    @Test
    fun automaticClipboardCopyFailureKeepsHistoryAndConnectionAvailable() {
        ConnectionFixture(
            phoneCopyReceivedClipboard = { throw IllegalStateException("Clipboard busy") },
        ).use { devices ->
            devices.pair()
            devices.pc.sendClipboard(devices.phoneStore.id, "Keep this in history")
            awaitCondition {
                devices.pc.state.value.clipboardSending
                    .isEmpty() &&
                    devices.phone.state.value.message ==
                    "Received clipboard text. Automatic copy failed; use Copy in clipboard history."
            }
            assertEquals("Clipboard sent to Test phone.", devices.pc.state.value.message)
            assertEquals(
                "Keep this in history",
                devices.phone.state.value.clipboardHistory
                    .single()
                    .text,
            )
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
            devices.phone.setAutoCopyClipboard(false)
            awaitCondition { devices.phone.state.value.autoCopyClipboard == false }
            devices.pc.sendClipboard(devices.phoneStore.id, "Still receiving")
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == "Still receiving"
            }
            assertEquals(2, devices.phone.state.value.clipboardHistory.size)
        }
    }

    @Test
    fun clipboardHistoryRetainsFiveNewestOnEachDeviceAndCanBeRemovedOrCleared() {
        ConnectionFixture().use { devices ->
            devices.pair()
            fillClipboardHistory(devices)
            val phoneHistory = devices.phone.state.value.clipboardHistory
            val pcHistory = devices.pc.state.value.clipboardHistory
            assertEquals(
                (7 downTo 3).map { "PC clipboard $it\n世界" },
                phoneHistory.map { it.text },
            )
            assertEquals(
                (7 downTo 3).map { "Phone clipboard $it\nनमस्ते" },
                pcHistory.map { it.text },
            )
            assertTrue(phoneHistory.all { it.sender.id == devices.pcStore.id })
            assertTrue(pcHistory.all { it.sender.id == devices.phoneStore.id })

            devices.phone.dismissClipboard(phoneHistory[2].id)
            assertEquals(
                listOf(7, 6, 4, 3).map { "PC clipboard $it\n世界" },
                devices.phone.state.value.clipboardHistory
                    .map { it.text },
            )
            devices.phone.dismissClipboard("stale")
            assertEquals(4, devices.phone.state.value.clipboardHistory.size)
            devices.phone.clearClipboardHistory()
            assertTrue(
                devices.phone.state.value.clipboardHistory
                    .isEmpty(),
            )
            assertEquals(null, devices.phone.state.value.receivedClipboard)
            assertEquals(pcHistory, devices.pc.state.value.clipboardHistory)

            devices.pc.sendClipboard(devices.phoneStore.id, "After clearing")
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == "After clearing"
            }
            assertEquals(1, devices.phone.state.value.clipboardHistory.size)
            devices.pc.clearClipboardHistory()
            assertTrue(
                devices.pc.state.value.clipboardHistory
                    .isEmpty(),
            )
            assertEquals(
                "After clearing",
                devices.phone.state.value.receivedClipboard
                    ?.text,
            )
        }
    }

    private fun fillClipboardHistory(devices: ConnectionFixture) {
        for (number in 1..7) {
            devices.pc.sendClipboard(devices.phoneStore.id, "PC clipboard $number\n世界")
            devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard $number\nनमस्ते")
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == "PC clipboard $number\n世界" &&
                    devices.pc.state.value.receivedClipboard
                        ?.text == "Phone clipboard $number\nनमस्ते" &&
                    devices.pc.state.value.clipboardSending
                        .isEmpty() &&
                    devices.phone.state.value.clipboardSending
                        .isEmpty()
            }
        }
    }

    @Test
    fun clipboardRejectsInvalidTextAndAcceptsMaximumPayload() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.pc.sendClipboard(devices.phoneStore.id, "")
            assertEquals("The clipboard contains no text.", devices.pc.state.value.message)
            devices.pc.sendClipboard(devices.phoneStore.id, "x".repeat(MAX_CLIPBOARD_BYTES + 1))
            assertEquals("Clipboard text must be at most 1 MiB.", devices.pc.state.value.message)
            devices.pc.sendClipboard(
                devices.phoneStore.id,
                "世".repeat(MAX_CLIPBOARD_BYTES / 3 + 1),
            )
            assertEquals("Clipboard text must be at most 1 MiB.", devices.pc.state.value.message)
            devices.pc.sendClipboard(devices.phoneStore.id, "\uD800")
            assertEquals(
                "Clipboard text contains unsupported characters.",
                devices.pc.state.value.message,
            )
            assertEquals(null, devices.phone.state.value.receivedClipboard)
            assertTrue(
                devices.pc.state.value.clipboardSending
                    .isEmpty(),
            )
            val maximum = "x".repeat(MAX_CLIPBOARD_BYTES)
            devices.pc.sendClipboard(devices.phoneStore.id, maximum)
            awaitCondition {
                devices.phone.state.value.receivedClipboard
                    ?.text == maximum &&
                    devices.pc.state.value.clipboardSending
                        .isEmpty()
            }
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }

    @Test
    fun clipboardCapabilitySurvivesReconnectAndClearsOnDisconnect() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.phone.disconnect(devices.pcStore.id)
            awaitCondition {
                !isConnected(devices.phone) && !isConnected(devices.pc) &&
                    devices.phone.state.value.clipboardPeers
                        .isEmpty() &&
                    devices.pc.state.value.clipboardPeers
                        .isEmpty()
            }
            devices.phone.connect(devices.pcStore.id)
            awaitCondition {
                isConnected(devices.pc) && isConnected(devices.phone) &&
                    devices.pcStore.id in devices.phone.state.value.clipboardPeers
            }
            devices.phone.sendClipboard(devices.pcStore.id, "After reconnect")
            awaitCondition {
                devices.pc.state.value.receivedClipboard
                    ?.text == "After reconnect"
            }
            devices.pc.revoke(devices.phoneStore.id)
            awaitCondition {
                devices.pc.state.value.clipboardPeers
                    .isEmpty() &&
                    devices.phone.state.value.clipboardPeers
                        .isEmpty()
            }
        }
    }
}
