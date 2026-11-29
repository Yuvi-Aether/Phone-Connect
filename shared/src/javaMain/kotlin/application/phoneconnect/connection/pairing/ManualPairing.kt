package application.phoneconnect.connection.pairing

import application.phoneconnect.connection.transport.PROTOCOL
import application.phoneconnect.connection.transport.configure
import application.phoneconnect.connection.transport.readBlock
import application.phoneconnect.connection.transport.tlsClientContext
import application.phoneconnect.connection.transport.writeBlock
import application.phoneconnect.model.Endpoint
import application.phoneconnect.pairing.PAIRING_CODE_ALPHABET
import application.phoneconnect.pairing.PAIRING_CODE_LENGTH
import application.phoneconnect.pairing.PairingPayload
import application.phoneconnect.security.fingerprint
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

internal const val LOOKUP_PAIRING_CODE = "LOOKUP_CODE"
private const val NONCE_BYTES = 32
private const val SALT_BYTES = 16
private val random = SecureRandom()

internal class ManualInvitation(
    val payload: PairingPayload,
) {
    val code: String =
        buildString {
            repeat(PAIRING_CODE_LENGTH) {
                append(
                    PAIRING_CODE_ALPHABET[
                        random.nextInt(
                            PAIRING_CODE_ALPHABET.length,
                        ),
                    ],
                )
            }
        }
    private val salt = randomBytes(SALT_BYTES)
    private val key = deriveKey(code, salt)

    fun proveToPhone(
        input: DataInputStream,
        output: DataOutputStream,
    ): Boolean {
        val phoneNonce = input.readExactBlock(NONCE_BYTES)
        val pcNonce = randomBytes(NONCE_BYTES)
        output.writeUTF("PROOF")
        output.writeBlock(salt)
        output.writeBlock(pcNonce)
        output.writeBlock(proof(key, payload.certificateFingerprint, phoneNonce, pcNonce, "pc"))
        output.flush()
        val phoneProof = input.readExactBlock(NONCE_BYTES)
        return MessageDigest.isEqual(
            phoneProof,
            proof(key, payload.certificateFingerprint, phoneNonce, pcNonce, "phone"),
        )
    }
}

internal fun lookupPairingOffer(
    endpoint: Endpoint,
    code: String,
    now: () -> Long,
    trackSocket: (SSLSocket, Boolean) -> Unit,
): PairingPayload {
    // This temporary TLS channel has no trust yet. Authenticate the presented certificate
    // with the code proof before sending phone data or relying on any PC identity.
    val socket = tlsClientContext { }.socketFactory.createSocket() as SSLSocket
    trackSocket(socket, true)
    try {
        socket.use {
            it.configure()
            it.soTimeout = LOOKUP_READ_TIMEOUT_MILLIS
            it.connect(InetSocketAddress(endpoint.host, endpoint.port), LOOKUP_CONNECT_TIMEOUT_MILLIS)
            it.startHandshake()
            val pin = fingerprint((it.session.peerCertificates.first() as X509Certificate).encoded)
            DataInputStream(it.inputStream).use { input ->
                DataOutputStream(it.outputStream).use { output ->
                    val phoneNonce = randomBytes(NONCE_BYTES)
                    output.writeUTF(PROTOCOL)
                    output.writeUTF(LOOKUP_PAIRING_CODE)
                    output.writeBlock(phoneNonce)
                    output.flush()
                    check(input.readUTF() == "PROOF")
                    val salt = input.readExactBlock(SALT_BYTES)
                    val pcNonce = input.readExactBlock(NONCE_BYTES)
                    val pcProof = input.readExactBlock(NONCE_BYTES)
                    val key = deriveKey(code, salt)
                    check(MessageDigest.isEqual(pcProof, proof(key, pin, phoneNonce, pcNonce, "pc")))
                    output.writeBlock(proof(key, pin, phoneNonce, pcNonce, "phone"))
                    output.flush()
                    val offer = PairingPayload.parse(input.readUTF(), now())
                    check(offer.certificateFingerprint == pin && offer.endpoint.port == endpoint.port)
                    // Use the address we actually reached, which can differ from the QR adapter.
                    return offer.copy(endpoint = endpoint)
                }
            }
        }
    } finally {
        trackSocket(socket, false)
    }
}

private fun DataInputStream.readExactBlock(size: Int): ByteArray =
    readBlock(size).also {
        require(it.size == size) { "Invalid pairing proof" }
    }

private fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

private fun deriveKey(
    code: String,
    salt: ByteArray,
): SecretKeySpec {
    val spec = PBEKeySpec(code.toCharArray(), salt, 120_000, 128)
    try {
        // PBKDF2-HMAC-SHA1 is available on every supported Android version.
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
        return SecretKeySpec(key, "HmacSHA256")
    } finally {
        spec.clearPassword()
    }
}

private fun proof(
    key: SecretKeySpec,
    certificatePin: String,
    phoneNonce: ByteArray,
    pcNonce: ByteArray,
    role: String,
): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(key)
        update("PhoneConnectCode1:$role:$certificatePin:".toByteArray())
        update(phoneNonce)
        doFinal(pcNonce)
    }

private const val LOOKUP_READ_TIMEOUT_MILLIS = 2500
private const val LOOKUP_CONNECT_TIMEOUT_MILLIS = 1500
