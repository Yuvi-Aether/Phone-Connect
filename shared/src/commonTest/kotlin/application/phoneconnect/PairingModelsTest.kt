package application.phoneconnect

import application.phoneconnect.files.TransferProgress
import application.phoneconnect.files.TransferRequest
import application.phoneconnect.files.TransferStatus
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PairingPayload
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PairingModelsTest {
    private val now = 1_800_000_000_000L
    private val offer =
        PairingPayload(
            DeviceIdentity(
                "9b053ce0-a232-4d0c-a82f-9353eb40a664",
                "My PC & 工作 💻",
                DevicePlatform.Windows,
            ),
            Endpoint("192.168.1.20", 47589),
            "a".repeat(64),
            "b".repeat(64),
            now + 120_000,
        )

    @Test
    fun qrPayloadRoundTripsUnicodeIdentity() {
        assertEquals(offer, PairingPayload.parse(offer.encode(), now))
    }

    @Test
    fun expiredAndExcessiveLifetimeCodesAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            PairingPayload.parse(
                offer.encode(),
                offer.expiresAtEpochMillis,
            )
        }
        assertFailsWith<IllegalArgumentException> { PairingPayload.parse(offer.encode(), now - 1) }
    }

    @Test
    fun malformedDuplicateAndUnknownFieldsAreRejected() {
        listOf(
            offer.encode() + "&v=1",
            offer.encode() + "&extra=1",
            offer.encode().replace("&id=", "&name="),
            offer.encode().replace("v=1", "v=2"),
            "https://example.com/",
            "x".repeat(2049),
        ).forEach {
            assertFailsWith<IllegalArgumentException> { PairingPayload.parse(it, now) }
        }
    }

    @Test
    fun tokenFingerprintAndDeviceIdentityAreValidated() {
        assertFailsWith<IllegalArgumentException> { offer.copy(token = "short") }
        assertFailsWith<IllegalArgumentException> {
            offer.copy(
                certificateFingerprint =
                    "Z".repeat(
                        64,
                    ),
            )
        }
        assertFailsWith<IllegalArgumentException> { offer.device.copy(id = "not-an-id") }
        assertFailsWith<IllegalArgumentException> { offer.device.copy(name = "\nPC") }
        assertFailsWith<IllegalArgumentException> { offer.device.copy(name = " ") }
    }

    @Test
    fun onlyLocalIpv4EndpointsAreAccepted() {
        listOf("10.0.0.1", "172.16.0.1", "192.168.2.1", "169.254.1.1", "127.0.0.1").forEach {
            Endpoint(it, 47589)
        }
        listOf(
            "8.8.8.8",
            "example.com",
            "192.168.0.256",
            "192.168.01.1",
            "172.32.0.1",
            "::1",
        ).forEach {
            assertFailsWith<IllegalArgumentException> { Endpoint(it, 47589) }
        }
        assertFailsWith<IllegalArgumentException> { Endpoint("10.0.0.1", 0) }
    }

    @Test
    fun transferProgressHandlesLargeAndEmptyFiles() {
        val file = TransferRequest("transfer", offer.device.id, "video.mp4", 2_000_000_000L)
        assertEquals(0.5f, TransferProgress(file, 1_000_000_000L).fraction)
        assertFailsWith<IllegalArgumentException> { TransferProgress(file, 2_000_000_001L) }
        assertFailsWith<IllegalArgumentException> { file.copy(fileName = "../escape") }
        assertFailsWith<IllegalArgumentException> { file.copy(sizeBytes = -1) }
        assertEquals(
            1f,
            TransferProgress(file.copy(sizeBytes = 0), status = TransferStatus.Completed).fraction,
        )
        assertEquals(
            1f,
            TransferProgress(file.copy(sizeBytes = 0), status = TransferStatus.Saving).fraction,
        )
        assertEquals(null, TransferProgress(file).remainingSeconds)
        val moving =
            TransferProgress(
                file,
                1_000_000_000L,
                TransferStatus.InProgress,
                bytesPerSecond = 300_000_000,
            )
        assertEquals(4L, moving.remainingSeconds)
        assertEquals(null, moving.copy(bytesPerSecond = 0).remainingSeconds)
        assertEquals(null, moving.copy(status = TransferStatus.Saving).remainingSeconds)
        assertFailsWith<IllegalArgumentException> { moving.copy(bytesPerSecond = -1) }
        val large = file.copy(sizeBytes = 8L * 1024 * 1024 * 1024)
        val halfway =
            TransferProgress(
                large,
                4L * 1024 * 1024 * 1024,
                TransferStatus.InProgress,
                bytesPerSecond = 64L * 1024 * 1024,
            )
        assertEquals(0.5f, halfway.fraction)
        assertEquals(64L, halfway.remainingSeconds)
        val maximum = file.copy(sizeBytes = Long.MAX_VALUE)
        assertEquals(
            1f,
            TransferProgress(maximum, Long.MAX_VALUE, TransferStatus.Completed).fraction,
        )
    }
}
