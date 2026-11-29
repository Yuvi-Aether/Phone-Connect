package application.phoneconnect.connection.transport

import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.fingerprint
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.KeyPair
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal const val PROTOCOL = "PHONE_CONNECT_1"
internal const val FILE_PROTOCOL = "PHONE_CONNECT_2"
internal const val FILE_BATCH_SUFFIX = "_BATCH"
internal const val CLIPBOARD_PROTOCOL = "PHONE_CONNECT_3"
internal const val CONTROL_PROTOCOL = "PHONE_CONNECT_4"
internal const val WEBCAM_PROTOCOL = "PHONE_CONNECT_5"
internal const val GAMEPAD_PROTOCOL = "PHONE_CONNECT_6"
internal const val GAMEPAD_GUIDE_PROTOCOL = "PHONE_CONNECT_7"
internal const val GAMEPAD_UDP_PROTOCOL = "PHONE_CONNECT_8"
internal val GAMEPAD_PROTOCOLS = setOf(GAMEPAD_PROTOCOL, GAMEPAD_GUIDE_PROTOCOL, GAMEPAD_UDP_PROTOCOL)
internal val REMOTE_PROTOCOLS = GAMEPAD_PROTOCOLS + setOf(CONTROL_PROTOCOL, WEBCAM_PROTOCOL)
internal val CLIPBOARD_PROTOCOLS = REMOTE_PROTOCOLS + CLIPBOARD_PROTOCOL
internal val WEBCAM_PROTOCOLS = GAMEPAD_PROTOCOLS + WEBCAM_PROTOCOL
internal const val PAIRING_REVOKED = "REVOKED"
internal const val IO_TIMEOUT_MILLIS = 15_000
internal const val NETWORK_BUFFER_SIZE = 1024 * 1024
internal const val INPUT_BUFFER_SIZE = 128 * 1024
internal const val HEARTBEAT_INTERVAL_MILLIS = 3000L

internal inline fun <T> SSLSocket.withDataStreams(block: (DataInputStream, DataOutputStream) -> T): T =
    SocketStreams(this).use { block(it.input, it.output) }

internal class SocketStreams(
    private val socket: SSLSocket,
) : AutoCloseable {
    private val bufferedInput = socket.inputStream.buffered(INPUT_BUFFER_SIZE)
    private val bufferedOutput = socket.outputStream.buffered(NETWORK_BUFFER_SIZE)
    val input = DataInputStream(bufferedInput)
    val output = DataOutputStream(bufferedOutput)

    // Close the socket without flushing bytes queued by a revoked session.
    override fun close() = socket.close()
}

internal fun DataOutputStream.writeDevice(device: DeviceIdentity) {
    writeUTF(device.id)
    writeUTF(device.name)
    writeUTF(device.platform.name)
}

internal fun DataInputStream.readDevice() = DeviceIdentity(readUTF(), readUTF(), DevicePlatform.valueOf(readUTF()))

internal fun DataOutputStream.writeRevoked() {
    writeUTF(PAIRING_REVOKED)
    flush()
}

internal fun DataOutputStream.writeBlock(bytes: ByteArray) {
    writeInt(bytes.size)
    write(bytes)
}

internal fun DataInputStream.readBlock(limit: Int): ByteArray {
    val size = readInt()
    require(size in 1..limit) { "Invalid protocol frame" }
    return ByteArray(size).also(::readFully)
}

internal fun proofData(
    mode: String,
    device: DeviceIdentity,
    token: String,
    challenge: ByteArray,
    protocol: String = PROTOCOL,
): ByteArray =
    ByteArrayOutputStream()
        .apply {
            DataOutputStream(this).use {
                it.writeUTF(protocol)
                it.writeUTF(mode)
                it.writeDevice(device)
                it.writeUTF(token)
                it.writeBlock(challenge)
            }
        }.toByteArray()

internal fun sign(
    keys: KeyPair,
    bytes: ByteArray,
): ByteArray =
    Signature.getInstance("SHA256withRSA").run {
        initSign(keys.private)
        update(bytes)
        sign()
    }

internal fun pinnedContext(expectedFingerprint: String): SSLContext =
    tlsClientContext { certificate ->
        if (!MessageDigest.isEqual(
                fingerprint(certificate.encoded).toByteArray(),
                expectedFingerprint.toByteArray(),
            )
        ) {
            throw CertificateException("PC identity changed. Revoke and pair again.")
        }
    }

internal fun tlsClientContext(checkCertificate: (X509Certificate) -> Unit): SSLContext {
    val context = SSLContext.getInstance("TLSv1.2")
    context.init(
        null,
        arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

                override fun checkClientTrusted(
                    chain: Array<X509Certificate>?,
                    authType: String?,
                ): Unit = throw CertificateException("Client certificates are not used")

                override fun checkServerTrusted(
                    chain: Array<X509Certificate>?,
                    authType: String?,
                ) {
                    val certificate =
                        chain?.firstOrNull() ?: throw CertificateException("Missing PC certificate")
                    certificate.checkValidity()
                    checkCertificate(certificate)
                }
            },
        ),
        null,
    )
    return context
}

internal fun SSLSocket.configure() {
    enabledProtocols = arrayOf("TLSv1.2")
    enabledCipherSuites =
        supportedCipherSuites
            .filter {
                it.startsWith("TLS_ECDHE_RSA_WITH_AES_") && "_GCM_" in it
            }.toTypedArray()
    require(enabledCipherSuites.isNotEmpty()) { "Secure TLS is unavailable" }
    soTimeout = IO_TIMEOUT_MILLIS
    tcpNoDelay = true
    sendBufferSize = NETWORK_BUFFER_SIZE
    receiveBufferSize = NETWORK_BUFFER_SIZE
}
