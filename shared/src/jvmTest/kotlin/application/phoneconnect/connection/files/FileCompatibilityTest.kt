package application.phoneconnect.connection.files

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileCompatibilityTest {
    @Test
    fun oldPhoneStaysConnectedWhenPcTriesToSendFile() {
        ConnectionFixture(phoneFiles = false).use { devices ->
            devices.pair()
            devices.pc.sendFile(
                devices.phoneStore.id,
                "test.txt",
                0,
            ) { error("Must not open file") }
            assertEquals(
                "Update Phone Connect on both devices to send files.",
                devices.pc.state.value.message,
            )
            assertTrue(
                devices.phone.state.value.incomingFiles
                    .isEmpty(),
            )
            devices.pc.rename("Still connected")
            awaitCondition {
                devices.phone.state.value.trustedDevices
                    .single()
                    .identity.name == "Still connected"
            }
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }

    @Test
    fun newPhoneCanPairAndReconnectWithOldPcWithoutSendingFileCommands() {
        ConnectionFixture(pcFiles = false).use { devices ->
            devices.pair()
            devices.phone.sendFile(
                devices.pcStore.id,
                "test.txt",
                0,
            ) { error("Must not open file") }
            assertEquals(
                "Update Phone Connect on both devices to send files.",
                devices.phone.state.value.message,
            )
            devices.phone.disconnect(devices.pcStore.id)
            awaitCondition { !isConnected(devices.pc) && !isConnected(devices.phone) }
            devices.phone.connect(devices.pcStore.id)
            awaitCondition { isConnected(devices.pc) && isConnected(devices.phone) }
            devices.phone.rename("Still connected")
            awaitCondition {
                devices.pc.state.value.trustedDevices
                    .single()
                    .identity.name == "Still connected"
            }
        }
    }

    @Test
    fun idleConnectionAndPendingDownloadStayConnectedAcrossReadTimeoutWindow() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.pc.sendFile(
                devices.phoneStore.id,
                "waiting.bin",
                0,
            ) { ByteArray(0).inputStream() }
            awaitCondition {
                devices.phone.state.value.incomingFiles
                    .isNotEmpty()
            }
            runBlocking {
                repeat(100) {
                    delay(200)
                    assertTrue(isConnected(devices.pc), "PC disconnected while waiting for consent")
                    assertTrue(
                        isConnected(devices.phone),
                        "Phone disconnected while waiting for consent",
                    )
                }
            }
            devices.phone.answerFileOffer(approve = true)
            awaitCondition { devices.pc.state.value.message == "Sent waiting.bin." }
        }
    }
}
