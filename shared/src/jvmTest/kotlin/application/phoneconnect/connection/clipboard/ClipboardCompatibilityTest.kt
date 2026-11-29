package application.phoneconnect.connection.clipboard

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyTransfer
import application.phoneconnect.files.SlowFileSource
import application.phoneconnect.files.TransferStatus
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClipboardCompatibilityTest {
    @Test
    fun phaseTwoPeersKeepFileSharingAndShowClipboardUpdateMessage() {
        for (oldPc in listOf(true, false)) {
            ConnectionFixture(pcClipboard = !oldPc, phoneClipboard = oldPc).use { devices ->
                devices.pair()
                assertTrue(
                    devices.pc.state.value.clipboardPeers
                        .isEmpty(),
                )
                assertTrue(
                    devices.phone.state.value.clipboardPeers
                        .isEmpty(),
                )
                val current = if (oldPc) devices.phone else devices.pc
                val peer = if (oldPc) devices.pcStore.id else devices.phoneStore.id
                current.sendClipboard(peer, "Unsupported")
                assertEquals(
                    "Update Phone Connect on both devices to share clipboard text.",
                    current.state.value.message,
                )
                assertEquals(null, devices.pc.state.value.receivedClipboard)
                assertEquals(null, devices.phone.state.value.receivedClipboard)
                devices.pc.sendFile(
                    devices.phoneStore.id,
                    "legacy.bin",
                    0,
                ) { ByteArray(0).inputStream() }
                awaitCondition {
                    devices.phone.state.value.incomingFiles
                        .isNotEmpty()
                }
                devices.phone.answerFileOffer(approve = true)
                awaitCondition { devices.pc.state.value.message == "Sent legacy.bin." }
                assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
            }
        }
    }

    @Test
    fun clipboardAndFileFramesCanShareTheConnection() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024) { it.toByte() }
            devices.pc.sendFile(
                devices.phoneStore.id,
                "concurrent.bin",
                payload.size.toLong(),
                open = SlowFileSource(payload)::open,
            )
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            devices.phone.answerFileOffer(approve = true)
            awaitCondition {
                devices.phone.onlyTransfer.bytesTransferred > 0
            }
            devices.phone.sendClipboard(devices.pcStore.id, "Phone clipboard during file")
            devices.pc.sendClipboard(devices.phoneStore.id, "PC clipboard during file")
            awaitCondition {
                devices.pc.state.value.receivedClipboard
                    ?.text == "Phone clipboard during file" &&
                    devices.phone.state.value.receivedClipboard
                        ?.text == "PC clipboard during file" &&
                    devices.pc.onlyTransfer.status == TransferStatus.Completed
            }
            assertTrue(
                payload.contentEquals(
                    File(
                        devices.directory,
                        "phone-concurrent.bin",
                    ).readBytes(),
                ),
            )
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }
}
