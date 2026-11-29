package application.phoneconnect.connection

import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.desktopCertificate
import application.phoneconnect.connection.desktopTlsContext
import application.phoneconnect.control.PcInput
import application.phoneconnect.control.RemoteFeature
import application.phoneconnect.control.RemotePhase
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.ConnectionStatus
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.fingerprint
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal class ConnectionFixture(
    pcFiles: Boolean = true,
    phoneFiles: Boolean = true,
    pcClipboard: Boolean = true,
    phoneClipboard: Boolean = true,
    pcCopyReceivedClipboard: ((String) -> Unit)? = null,
    phoneCopyReceivedClipboard: ((String) -> Unit)? = null,
    private val beforeSave: () -> Unit = {},
    pcInput: PcInput? = null,
    pcWebcam: Boolean = true,
    pcGamepad: (() -> PcGamepad)? = null,
    phoneGamepad: Boolean = pcGamepad != null,
) : AutoCloseable {
    val directory: File = Files.createTempDirectory("phone-connect-test").toFile()
    val pcStore = InstallationStore(File(directory, "pc"), DevicePlatform.Windows, "Test PC")
    val phoneStore =
        InstallationStore(File(directory, "phone"), DevicePlatform.Android, "Test phone")
    val certificate = desktopCertificate(pcStore)
    val pc =
        Controller(
            pcStore,
            desktopTlsContext(pcStore, certificate),
            fingerprint(certificate.encoded),
            0,
            saveDownload = { file, name -> save(file, "pc-$name") },
            fileTransferEnabled = pcFiles,
            clipboardEnabled = pcClipboard,
            copyReceivedClipboard = pcCopyReceivedClipboard,
            pcInput = pcInput,
            webcamEnabled = pcWebcam,
            openGamepad = pcGamepad,
        )
    var phone =
        Controller(
            phoneStore,
            saveDownload = { file, name -> save(file, "phone-$name") },
            fileTransferEnabled = phoneFiles,
            clipboardEnabled = phoneClipboard,
            copyReceivedClipboard = phoneCopyReceivedClipboard,
            gamepadEnabled = phoneGamepad,
        )

    private fun save(
        file: File,
        name: String,
    ): String {
        beforeSave()
        file.copyTo(File(directory, name))
        return directory.path
    }

    fun invitation(): PairingPayload {
        var requested = pc.state.value.offer != null
        awaitCondition {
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
        awaitCondition { pc.state.value.incomingDevice != null }
        assertTrue(
            pcStore.trustedDevices().isEmpty(),
            "Scanning alone must not establish trust",
        )
        pc.approveIncomingDevice(true)
        awaitCondition { isConnected(pc) && isConnected(phone) }
    }

    fun requestConsent(feature: RemoteFeature) {
        phone.requestRemote(pcStore.id, feature)
        pc.awaitRemotePhase(RemotePhase.AwaitingConsent)
    }

    fun approveRemote(feature: RemoteFeature) {
        pc.approveRemote(phoneStore.id, feature, true)
        phone.awaitRemotePhase(RemotePhase.Active)
    }

    fun pairPhone(other: Controller) {
        other.scanPairingCode(invitation().encode())
        other.confirmScannedDevice()
        awaitCondition {
            pc.state.value.incomingDevice
                ?.id == other.state.value.device.id
        }
        pc.approveIncomingDevice(true)
        awaitCondition { isConnected(other) }
    }

    override fun close() {
        phone.close()
        pc.close()
        val temporaryRoot =
            java.nio.file.Path
                .of(System.getProperty("java.io.tmpdir"))
                .toRealPath()
        check(directory.toPath().toRealPath().startsWith(temporaryRoot))
        directory.deleteRecursively()
    }
}

internal fun isConnected(controller: Controller): Boolean =
    controller.state.value.connections
        .any { it.status == ConnectionStatus.Connected }

internal fun awaitCondition(condition: () -> Boolean) =
    runBlocking {
        withTimeout(CONNECTION_TEST_TIMEOUT_MILLIS) { while (!condition()) delay(CONNECTION_POLL_MILLIS) }
    }

private const val CONNECTION_TEST_TIMEOUT_MILLIS = 12_000L
private const val CONNECTION_POLL_MILLIS = 20L
