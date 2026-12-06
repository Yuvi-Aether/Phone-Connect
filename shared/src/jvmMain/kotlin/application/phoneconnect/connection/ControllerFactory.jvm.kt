package application.phoneconnect.connection

import application.phoneconnect.control.PcInput
import application.phoneconnect.files.clearIncompleteDownloads
import application.phoneconnect.files.saveDownload
import application.phoneconnect.gamepad.PcGamepad
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.fingerprint
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType
import java.nio.file.attribute.AclFileAttributeView
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

fun createController(
    copyReceivedClipboard: ((String) -> Unit)? = null,
    pcInput: PcInput? = null,
    openGamepad: (() -> PcGamepad)? = null,
): Controller {
    val directory = desktopStorageDirectory()
    protectDesktopDirectory(directory)
    clearIncompleteDownloads(directory)
    val store =
        InstallationStore(
            directory,
            DevicePlatform.Windows,
            System.getenv("COMPUTERNAME") ?: "Windows PC",
        )
    val certificate = desktopCertificate(store)
    return Controller(
        store,
        desktopTlsContext(store, certificate),
        fingerprint(certificate.encoded),
        saveDownload = ::saveDownload,
        copyReceivedClipboard = copyReceivedClipboard,
        pcInput = pcInput,
        openGamepad = openGamepad,
    )
}

internal fun desktopStorageDirectory(): File =
    File(System.getenv("LOCALAPPDATA") ?: System.getProperty("user.home"), "PhoneConnect")

internal fun protectDesktopDirectory(directory: File) {
    check(directory.isDirectory || directory.mkdirs()) { "Cannot create Phone Connect storage" }
    val path = directory.toPath()
    val acl = Files.getFileAttributeView(path, AclFileAttributeView::class.java)
    if (acl != null) {
        // The JVM user.name can differ from the Windows account (for example after an account rename).
        // The newly created per-user directory's owner is the authoritative Windows principal.
        val principal = Files.getOwner(path)
        acl.acl =
            listOf(
                AclEntry
                    .newBuilder()
                    .setType(AclEntryType.ALLOW)
                    .setPrincipal(principal)
                    .setPermissions(AclEntryPermission.values().toSet())
                    .setFlags(AclEntryFlag.FILE_INHERIT, AclEntryFlag.DIRECTORY_INHERIT)
                    .build(),
            )
    } else {
        check(
            directory.setReadable(false, false) &&
                directory.setWritable(
                    false,
                    false,
                ) && directory.setExecutable(false, false) &&
                directory.setReadable(
                    true,
                    true,
                ) && directory.setWritable(true, true) && directory.setExecutable(true, true),
        )
    }
}

/** Persist the certificate: its QR fingerprint must remain stable across restarts. */
fun desktopCertificate(store: InstallationStore): java.security.cert.X509Certificate {
    val file = File(store.directory, "server.cer")
    if (!file.exists()) {
        val now = System.currentTimeMillis()
        val subject = X500Name("CN=Phone Connect ${store.id}")
        val certificate =
            JcaX509v3CertificateBuilder(
                subject,
                BigInteger(160, SecureRandom()),
                Date(now - 86_400_000L),
                Date(now + 10L * 365 * 86_400_000),
                subject,
                store.keys.public,
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(store.keys.private))
        file.writeBytes(certificate.encoded)
    }
    return file.inputStream().use {
        (
            CertificateFactory
                .getInstance("X.509")
                .generateCertificate(it) as java.security.cert.X509Certificate
        ).also { cert ->
            cert.checkValidity()
            check(cert.publicKey == store.keys.public) { "PC certificate does not match device identity" }
        }
    }
}

fun desktopTlsContext(
    store: InstallationStore,
    certificate: java.security.cert.X509Certificate,
): SSLContext {
    val password =
        CharArray(32).also { chars ->
            val random = SecureRandom()
            chars.indices.forEach { chars[it] = (33 + random.nextInt(90)).toChar() }
        }
    val keyStore =
        KeyStore.getInstance("PKCS12").apply {
            load(null, password)
            setKeyEntry("device", store.keys.private, password, arrayOf(certificate))
        }
    val managers =
        KeyManagerFactory
            .getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, password) }
    password.fill('\u0000')
    return SSLContext
        .getInstance("TLSv1.2")
        .apply { init(managers.keyManagers, null, SecureRandom()) }
}
