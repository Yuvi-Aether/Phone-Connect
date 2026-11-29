package application.phoneconnect.connection.files

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyTransfer
import application.phoneconnect.files.SlowFileSource
import application.phoneconnect.files.TransferStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FileCancellationTest {
    @Test
    fun eitherDeviceCanCancelStreamingInBothDirectionsAndSendAgain() {
        for (sendFromPc in listOf(true, false)) {
            for (cancelFromReceiver in listOf(true, false)) {
                cancelStreamingAndSendAgain(sendFromPc, cancelFromReceiver)
            }
        }
    }

    private fun cancelStreamingAndSendAgain(
        sendFromPc: Boolean,
        cancelFromReceiver: Boolean,
    ) {
        ConnectionFixture().use { devices ->
            devices.pair()
            val sender = if (sendFromPc) devices.pc else devices.phone
            val receiver = if (sendFromPc) devices.phone else devices.pc
            val receiverStore = if (sendFromPc) devices.phoneStore else devices.pcStore
            val payload = ByteArray(2 * 1024 * 1024)
            sender.sendFile(
                receiverStore.id,
                "cancel.bin",
                payload.size.toLong(),
                open = SlowFileSource(payload)::open,
            )
            awaitCondition {
                receiver.state.value.incomingFiles
                    .isNotEmpty()
            }
            receiver.answerFileOffer(approve = true)
            awaitCondition {
                receiver.onlyTransfer.bytesTransferred > 0
            }
            val cancelling = if (cancelFromReceiver) receiver else sender
            cancelling.cancelTransfer(
                cancelling.onlyTransfer.request.id,
            )
            awaitCondition {
                sender.state.value.message == "Cancelled cancel.bin." &&
                    receiver.onlyTransfer.status == TransferStatus.Cancelled
            }
            awaitCondition { receiverStore.directory.listFiles()!!.none { it.extension == "part" } }
            assertTrue(isConnected(sender) && isConnected(receiver))
            assertTrue(
                receiver.onlyTransfer.bytesTransferred < payload.size,
            )

            sendAfterCancellation(sender, receiver, receiverStore.id)
        }
    }

    private fun sendAfterCancellation(
        sender: Controller,
        receiver: Controller,
        recipient: String,
    ) {
        sender.sendFile(recipient, "next.bin", 3) {
            byteArrayOf(
                1,
                2,
                3,
            ).inputStream()
        }
        awaitCondition {
            receiver.state.value.incomingFiles
                .isNotEmpty()
        }
        receiver.answerFileOffer(approve = true)
        awaitCondition { sender.state.value.message == "Sent next.bin." }
        assertEquals(
            TransferStatus.Completed,
            receiver.state.value.transfers
                .last()
                .status,
        )
    }

    @Test
    fun simultaneousCancellationLeavesConnectionUsable() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024)
            devices.pc.sendFile(
                devices.phoneStore.id,
                "cancel.bin",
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
            devices.phone.cancelTransfer(
                devices.phone.onlyTransfer.request.id,
            )
            devices.pc.cancelTransfer(
                devices.pc.onlyTransfer.request.id,
            )
            awaitCondition {
                devices.pc.state.value.message == "Cancelled cancel.bin." &&
                    devices.phone.onlyTransfer.status == TransferStatus.Cancelled
            }
            devices.pc.rename("Connection survived")
            awaitCondition {
                devices.phone.state.value.trustedDevices
                    .single()
                    .identity.name == "Connection survived"
            }
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
        }
    }
}
