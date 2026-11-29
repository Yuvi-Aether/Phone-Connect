package application.phoneconnect.connection.files

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.answerFileOffer
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.onlyTransfer
import application.phoneconnect.files.SlowFileSource
import application.phoneconnect.files.TransferDirection
import application.phoneconnect.files.TransferStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FileProgressTest {
    @Test
    fun progressShowsLiveBytesSpeedAndSavingBeforeCompletion() {
        val finishSaving = CountDownLatch(1)
        try {
            ConnectionFixture(beforeSave = {
                check(
                    finishSaving.await(
                        10,
                        TimeUnit.SECONDS,
                    ),
                )
            }).use { devices ->
                devices.pair()
                val payload = ByteArray(2 * 1024 * 1024 + 13) { it.toByte() }
                devices.pc.sendFile(
                    devices.phoneStore.id,
                    "progress.bin",
                    payload.size.toLong(),
                    open = SlowFileSource(payload)::open,
                )
                awaitCondition {
                    devices.phone.state.value.incomingFiles
                        .isNotEmpty()
                }
                assertEquals(
                    TransferStatus.Queued,
                    devices.pc.onlyTransfer.status,
                )
                assertEquals(
                    0L,
                    devices.phone.onlyTransfer.bytesTransferred,
                )
                devices.phone.answerFileOffer(approve = true)
                assertLiveAndSavingProgress(devices, payload.size.toLong())
                finishSaving.countDown()
                awaitCondition {
                    devices.pc.onlyTransfer.status == TransferStatus.Completed
                }
                assertEquals(
                    TransferStatus.Completed,
                    devices.phone.onlyTransfer.status,
                )
                assertTrue(
                    payload.contentEquals(
                        File(
                            devices.directory,
                            "phone-progress.bin",
                        ).readBytes(),
                    ),
                )
            }
        } finally {
            finishSaving.countDown()
        }
    }

    private fun assertLiveAndSavingProgress(
        devices: ConnectionFixture,
        size: Long,
    ) {
        awaitCondition {
            listOf(devices.pc, devices.phone).all { controller ->
                controller.onlyTransfer.let {
                    it.status == TransferStatus.InProgress &&
                        it.bytesTransferred in 1 until size &&
                        it.bytesPerSecond > 0 &&
                        it.remainingSeconds != null
                }
            }
        }
        assertEquals(
            TransferDirection.Sending,
            devices.pc.onlyTransfer.direction,
        )
        assertEquals(
            TransferDirection.Receiving,
            devices.phone.onlyTransfer.direction,
        )
        awaitCondition {
            devices.pc.onlyTransfer.status == TransferStatus.Saving &&
                devices.phone.onlyTransfer.status == TransferStatus.Saving
        }
        assertEquals(
            size,
            devices.phone.onlyTransfer.bytesTransferred,
        )
    }

    @Test
    fun savingWaitsForConfirmationBeyondSixtyFiveSeconds() {
        val finishSaving = CountDownLatch(1)
        try {
            ConnectionFixture(beforeSave = {
                check(
                    finishSaving.await(
                        85,
                        TimeUnit.SECONDS,
                    ),
                )
            }).use { devices ->
                devices.pair()
                devices.pc.sendFile(devices.phoneStore.id, "saving.bin", 3) {
                    byteArrayOf(
                        1,
                        2,
                        3,
                    ).inputStream()
                }
                awaitCondition {
                    devices.phone.state.value.incomingFiles
                        .isNotEmpty()
                }
                devices.phone.answerFileOffer(approve = true)
                awaitCondition {
                    devices.pc.onlyTransfer.status == TransferStatus.Saving
                }
                runBlocking {
                    repeat(66) {
                        delay(1000)
                        assertEquals(
                            TransferStatus.Saving,
                            devices.pc.onlyTransfer.status,
                        )
                        assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
                    }
                }
                finishSaving.countDown()
                awaitCondition {
                    devices.pc.onlyTransfer.status == TransferStatus.Completed
                }
                assertTrue(
                    byteArrayOf(1, 2, 3).contentEquals(
                        File(devices.directory, "phone-saving.bin").readBytes(),
                    ),
                )
            }
        } finally {
            finishSaving.countDown()
        }
    }

    @Test
    fun disconnectedTransferStopsProgressAndRemovesPartialDownload() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val payload = ByteArray(2 * 1024 * 1024)
            devices.pc.sendFile(
                devices.phoneStore.id,
                "interrupted.bin",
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
            devices.phone.disconnect(devices.pcStore.id)
            awaitCondition {
                devices.pc.onlyTransfer.status == TransferStatus.Failed &&
                    devices.phone.onlyTransfer.status == TransferStatus.Failed
            }
            awaitCondition {
                devices.phoneStore.directory
                    .listFiles()!!
                    .none { it.extension == "part" }
            }
            assertTrue(
                devices.phone.onlyTransfer.bytesTransferred < payload.size,
            )
            assertFalse(File(devices.directory, "phone-interrupted.bin").exists())
        }
    }

    @Test
    fun saveFailureShowsFailureAtBothEndsAndKeepsConnection() {
        ConnectionFixture(beforeSave = { throw java.io.IOException("Test save failure") }).use { devices ->
            devices.pair()
            devices.phone.sendFile(devices.pcStore.id, "failure.bin", 3) {
                byteArrayOf(
                    1,
                    2,
                    3,
                ).inputStream()
            }
            awaitCondition {
                devices.pc.state.value.incomingFiles
                    .isNotEmpty()
            }
            devices.pc.answerFileOffer(approve = true)
            awaitCondition {
                devices.pc.onlyTransfer.status == TransferStatus.Failed &&
                    devices.phone.onlyTransfer.status == TransferStatus.Failed
            }
            assertTrue(isConnected(devices.pc) && isConnected(devices.phone))
            assertFalse(File(devices.directory, "pc-failure.bin").exists())
        }
    }
}
