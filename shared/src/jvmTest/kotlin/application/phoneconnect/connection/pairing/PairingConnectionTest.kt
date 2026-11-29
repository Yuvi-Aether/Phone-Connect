package application.phoneconnect.connection.pairing

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import application.phoneconnect.connection.pairing.findPairingEndpoints
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import java.io.File
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PairingConnectionTest {
    @Test
    fun changingNetworkAddressPreservesTrustAndRejectsPublicAddresses() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.phone.setWebcamCamera(false)
            devices.phone.setWebcamMirrored(true)
            val pc = devices.pcStore.id
            devices.phone.disconnect(pc)
            awaitCondition { !isConnected(devices.pc) && !isConnected(devices.phone) }
            devices.phone.connectToAddress(pc, "8.8.8.8")
            assertTrue(
                devices.phone.state.value.message!!
                    .contains("local IPv4"),
            )
            devices.phone.connectToAddress(pc, "127.0.0.1")
            awaitCondition { isConnected(devices.pc) && isConnected(devices.phone) }
            assertEquals(1, devices.phone.state.value.trustedDevices.size)
            assertEquals(null, devices.pc.state.value.incomingDevice)
            assertEquals(false, devices.phone.state.value.webcamFrontCamera)
            assertEquals(true, devices.phone.state.value.webcamMirrored)
        }
    }

    @Test
    fun manualCodeFindsPcAndUsesTheSameSingleUseInvitationAsQr() {
        ConnectionFixture().use { devices ->
            val offer = devices.invitation()
            val code = requireNotNull(devices.pc.state.value.manualCode)
            val endpoints =
                findPairingEndpoints(offer.endpoint.port, listOf(InetAddress.getLoopbackAddress()))
            assertTrue(
                endpoints.contains(offer.endpoint),
                "An active invitation is discoverable via UDP",
            )

            devices.phone.close()
            devices.phone = Controller(devices.phoneStore, listenPort = offer.endpoint.port)
            val wrong = if (code.startsWith('0')) "1" else "0"
            devices.phone.findPcByCode(wrong + code.drop(1), offer.endpoint.host)
            awaitCondition { !devices.phone.state.value.findingPc }
            assertEquals(null, devices.phone.state.value.scannedOffer)
            assertEquals(null, devices.pc.state.value.incomingDevice)

            devices.phone.findPcByCode(
                code.lowercase().chunked(4).joinToString("-"),
                offer.endpoint.host,
            )
            awaitCondition { !devices.phone.state.value.findingPc }
            assertEquals(offer, devices.phone.state.value.scannedOffer)
            assertEquals(
                null,
                devices.pc.state.value.incomingDevice,
                "Lookup alone must not start pairing",
            )
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            devices.phone.confirmScannedDevice()
            awaitCondition { devices.pc.state.value.incomingDevice != null }
            assertEquals(null, devices.pc.state.value.manualCode)
            assertEquals(null, devices.pc.state.value.offer)
            devices.pc.approveIncomingDevice(true)
            awaitCondition { isConnected(devices.phone) && isConnected(devices.pc) }

            devices.phone.disconnect(devices.pcStore.id)
            awaitCondition { !isConnected(devices.pc) }
            devices.startPair(offer)
            awaitCondition { !devices.phone.state.value.busy }
            assertFalse(isConnected(devices.phone))
            assertEquals(null, devices.pc.state.value.incomingDevice)
        }
    }

    @Test
    fun confirmedPairingPersistsAndReconnectsWithNameUpdates() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pcId = devices.pcStore.id
            devices.pc.rename("Renamed PC")
            devices.phone.rename("Renamed phone")
            awaitCondition {
                devices.phone.state.value.trustedDevices
                    .single()
                    .identity.name == "Renamed PC" &&
                    devices.pc.state.value.trustedDevices
                        .single()
                        .identity.name == "Renamed phone"
            }
            devices.phone.setTheme(ThemePreference.Dark)
            awaitCondition { devices.phone.state.value.theme == ThemePreference.Dark }
            devices.phone.disconnect(pcId)
            awaitCondition { !isConnected(devices.pc) }
            devices.phone.close()
            val restored =
                InstallationStore(
                    File(devices.directory, "phone"),
                    DevicePlatform.Android,
                    "Ignored",
                )
            assertEquals(devices.phoneStore.id, restored.id)
            assertEquals(ThemePreference.Dark, restored.theme)
            assertEquals(devices.phoneStore.keys.public, restored.keys.public)
            devices.phone = Controller(restored)
            devices.phone.connect(pcId)
            awaitCondition { isConnected(devices.pc) && isConnected(devices.phone) }
            assertEquals(
                null,
                devices.pc.state.value.incomingDevice,
                "Reconnect does not prompt for pairing",
            )
        }
    }

    @Test
    fun pcRejectionDoesNotSaveTrustAndConsumesInvitation() {
        ConnectionFixture().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer)
            awaitCondition { devices.pc.state.value.incomingDevice != null }
            devices.pc.approveIncomingDevice(false)
            awaitCondition { !devices.phone.state.value.busy }
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            devices.startPair(offer)
            awaitCondition { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            assertFalse(isConnected(devices.phone))
        }
    }

    @Test
    fun incorrectCertificatePinAndTokenAreRejected() {
        ConnectionFixture().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer.copy(certificateFingerprint = "0".repeat(64)))
            awaitCondition { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            devices.startPair(offer.copy(token = "0".repeat(64)))
            awaitCondition { !devices.phone.state.value.busy }
            assertEquals(null, devices.pc.state.value.incomingDevice)
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
        }
    }

    @Test
    fun successfulInvitationCannotBeReplayed() {
        ConnectionFixture().use { devices ->
            val offer = devices.invitation()
            devices.startPair(offer)
            awaitCondition { devices.pc.state.value.incomingDevice != null }
            devices.pc.approveIncomingDevice(true)
            awaitCondition { isConnected(devices.phone) }
            devices.phone.disconnect(devices.pcStore.id)
            awaitCondition { !isConnected(devices.pc) }
            awaitCondition { !isConnected(devices.phone) && !devices.phone.state.value.busy }
            devices.startPair(offer)
            awaitCondition { !devices.phone.state.value.busy }
            assertFalse(isConnected(devices.phone))
            assertEquals(null, devices.pc.state.value.incomingDevice)
        }
    }

    @Test
    fun differentPrivateKeyCannotReconnectAsTrustedDevice() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.pc.setAlwaysAllowControl(devices.phoneStore.id, true)
            awaitCondition {
                devices.pc.state.value.trustedDevices.any {
                    it.identity.id == devices.phoneStore.id &&
                        it.alwaysAllowControl == true
                }
            }
            val trust = devices.phoneStore.trustedDevices().single()
            devices.phone.close()
            awaitCondition { !isConnected(devices.pc) }
            val impostor =
                InstallationStore(
                    File(devices.directory, "impostor"),
                    DevicePlatform.Android,
                    "Test phone",
                )
            impostor.saveTrust(trust)
            val identityFile = File(impostor.directory, "identity.properties")
            val identity = java.util.Properties().apply { identityFile.inputStream().use(::load) }
            identity.setProperty("id", devices.phoneStore.id)
            identityFile.outputStream().use { identity.store(it, "Spoofed public identity for negative test") }
            devices.phone =
                Controller(InstallationStore(impostor.directory, DevicePlatform.Android, "Ignored"))
            devices.phone.connect(devices.pcStore.id)
            awaitCondition { !devices.phone.state.value.busy }
            assertFalse(isConnected(devices.phone))
        }
    }

    @Test
    fun qrModulesDecodeToTheExactPairingPayload() {
        ConnectionFixture().use { devices ->
            val text = devices.invitation().encode()
            val qr = application.phoneconnect.pairing.pairingQrCode(text)
            val scale = 5
            val pixels =
                IntArray(qr.size * qr.size * scale * scale) { index ->
                    val x = index % (qr.size * scale) / scale
                    val y = index / (qr.size * scale) / scale
                    if (qr.darkModules[y * qr.size + x]) 0xff000000.toInt() else 0xffffffff.toInt()
                }
            val source =
                com.google.zxing.RGBLuminanceSource(qr.size * scale, qr.size * scale, pixels)
            val bitmap =
                com.google.zxing.BinaryBitmap(
                    com.google.zxing.common
                        .HybridBinarizer(source),
                )
            // This raster is an aligned QR image with no camera distortion or surrounding scene.
            val hints = mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true)
            assertEquals(
                text,
                com.google.zxing.qrcode
                    .QRCodeReader()
                    .decode(bitmap, hints)
                    .text,
            )
        }
    }
}
