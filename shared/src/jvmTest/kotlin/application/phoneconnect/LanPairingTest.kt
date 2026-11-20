package application.phoneconnect

import application.phoneconnect.connection.LanController
import application.phoneconnect.connection.findPairingEndpoints
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.fingerprint
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LanPairingTest {
    private class Devices : AutoCloseable {
        val directory = Files.createTempDirectory("phone-connect-test").toFile()
        val pcStore = InstallationStore(File(directory, "pc"), DevicePlatform.Windows, "Test PC")
        val phoneStore = InstallationStore(File(directory, "phone"), DevicePlatform.Android, "Test phone")
        val certificate = desktopCertificate(pcStore)
        val pc = LanController(pcStore, desktopTlsContext(pcStore, certificate), fingerprint(certificate.encoded), 0)
        var phone = LanController(phoneStore)

        fun invitation(): PairingPayload {
            await {
                if (pc.state.value.offer == null) pc.createPairingCode("127.0.0.1")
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
    fun manualCodeFindsPcAndUsesTheSameSingleUseInvitationAsQr() {
        Devices().use { devices ->
            val offer = devices.invitation()
            val code = requireNotNull(devices.pc.state.value.manualCode)
            val endpoints = findPairingEndpoints(offer.endpoint.port, listOf(InetAddress.getLoopbackAddress()))
            assertTrue(endpoints.contains(offer.endpoint), "An active invitation is discoverable via UDP")

            devices.phone.close()
            devices.phone = LanController(devices.phoneStore, listenPort = offer.endpoint.port)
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
            devices.phone = LanController(restored)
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

            devices.phone = LanController(devices.phoneStore)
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
            devices.phone = LanController(InstallationStore(impostor.directory, DevicePlatform.Android, "Ignored"))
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
        private fun connected(controller: LanController) = controller.state.value.connections.any { it.status == ConnectionStatus.Connected }
        private fun await(condition: () -> Boolean) = runBlocking {
            withTimeout(12_000) { while (!condition()) delay(20) }
        }
    }
}
