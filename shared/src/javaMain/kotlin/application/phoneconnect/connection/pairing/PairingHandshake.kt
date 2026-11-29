package application.phoneconnect.connection.pairing

import application.phoneconnect.connection.transport.IO_TIMEOUT_MILLIS
import application.phoneconnect.connection.transport.PAIRING_REVOKED
import application.phoneconnect.connection.transport.PROTOCOL
import application.phoneconnect.connection.transport.proofData
import application.phoneconnect.connection.transport.readBlock
import application.phoneconnect.connection.transport.readDevice
import application.phoneconnect.connection.transport.sign
import application.phoneconnect.connection.transport.writeBlock
import application.phoneconnect.connection.transport.writeDevice
import application.phoneconnect.connection.transport.writeRevoked
import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import application.phoneconnect.security.publicKey
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import javax.net.ssl.SSLSocket
import kotlin.io.encoding.Base64

internal class PairingHandshake(
    private val store: InstallationStore,
    private val invitations: PairingInvitations,
    private val trusted: TrustedPeers,
) {
    fun authenticatePc(
        socket: SSLSocket,
        input: DataInputStream,
        output: DataOutputStream,
        expected: DeviceIdentity,
        token: String,
        protocol: String,
    ): DeviceIdentity {
        val local = store.identity()
        val mode = if (token.isEmpty()) "CONNECT" else "PAIR"
        output.writeUTF(protocol)
        output.writeUTF(mode)
        output.writeDevice(local)
        output.writeUTF(Base64.Default.encode(store.keys.public.encoded))
        output.writeUTF(token)
        output.flush()
        val greeting =
            try {
                input.readUTF()
            } catch (error: EOFException) {
                if (protocol != PROTOCOL) throw LegacyProtocolRequired()
                throw error
            }
        check(greeting == "CHALLENGE") { "PC refused this connection. Pair again." }
        val challenge = input.readBlock(CHALLENGE_BYTES)
        output.writeBlock(
            sign(
                store.keys,
                proofData(mode, local, token, challenge, protocol),
            ),
        )
        output.flush()
        // Desktop consent can take longer than normal network traffic.
        socket.soTimeout = PAIRING_RESPONSE_TIMEOUT_MILLIS
        val response = input.readUTF()
        checkPcTrust(response, token)
        check(response == "ACCEPT") { "Pairing was rejected, expired, or revoked. Create a new code." }
        val remote = input.readDevice()
        check(remote.id == expected.id && remote.platform == DevicePlatform.Windows) { "Unexpected PC identity" }
        output.writeUTF("ACK")
        output.flush()
        val ready = input.readUTF()
        checkPcTrust(ready, token)
        check(ready == "READY") { "PC could not save pairing" }
        socket.soTimeout = IO_TIMEOUT_MILLIS
        return remote
    }

    suspend fun authenticatePhone(
        input: DataInputStream,
        output: DataOutputStream,
        protocol: String,
        isConnected: (String) -> Boolean,
    ): PhoneHandshake? {
        val mode = input.readUTF()
        if (mode == LOOKUP_PAIRING_CODE) {
            invitations.sendPairingOffer(input, output)
            return null
        }
        return authenticatePhone(input, output, protocol, isConnected, mode)
    }

    private suspend fun authenticatePhone(
        input: DataInputStream,
        output: DataOutputStream,
        protocol: String,
        isConnected: (String) -> Boolean,
        mode: String,
    ): PhoneHandshake? {
        require(mode == "PAIR" || mode == "CONNECT")
        val remote = input.readDevice()
        require(remote.platform == DevicePlatform.Android)
        val encodedKey = input.readUTF()
        require(encodedKey.length in 1..MAX_PUBLIC_KEY_LENGTH)
        val key = publicKey(encodedKey)
        require((key as java.security.interfaces.RSAPublicKey).modulus.bitLength() in MIN_RSA_BITS..MAX_RSA_BITS)
        val token = input.readUTF()
        require(token.length <= MAX_TOKEN_LENGTH)
        if (mode == "CONNECT") {
            require(token.isEmpty())
        } else {
            invitations.validateInvitation(token)
        }
        verifyPhone(input, output, key, mode, remote, token, protocol)
        if (!approvePhone(mode, remote, encodedKey, token, output)) return null
        check(!isConnected(remote.id)) { "Device already connected" }
        output.writeUTF("ACCEPT")
        output.writeDevice(store.identity())
        output.flush()
        check(input.readUTF() == "ACK")
        return PhoneHandshake(remote, encodedKey, mode == "PAIR")
    }

    private fun verifyPhone(
        input: DataInputStream,
        output: DataOutputStream,
        key: PublicKey,
        mode: String,
        remote: DeviceIdentity,
        token: String,
        protocol: String,
    ) {
        val challenge = ByteArray(CHALLENGE_BYTES).also(SecureRandom()::nextBytes)
        output.writeUTF("CHALLENGE")
        output.writeBlock(challenge)
        output.flush()
        val proof = input.readBlock(MAX_SIGNATURE_BYTES)
        check(
            Signature.getInstance("SHA256withRSA").run {
                initVerify(key)
                update(proofData(mode, remote, token, challenge, protocol))
                verify(proof)
            },
        ) { "Device authentication failed" }
    }

    private fun checkPcTrust(
        response: String,
        token: String,
    ) {
        if (response == PAIRING_REVOKED && token.isEmpty()) throw PairingNoLongerTrusted()
    }

    private suspend fun approvePhone(
        mode: String,
        remote: DeviceIdentity,
        key: String,
        token: String,
        output: DataOutputStream,
    ): Boolean =
        when {
            mode == "CONNECT" && !trusted.trustsPhone(remote.id, key) -> {
                output.writeRevoked()
                false
            }

            mode == "PAIR" && !invitations.confirmPhone(remote, token) -> {
                output.writeUTF("REJECT")
                output.flush()
                false
            }

            else -> {
                true
            }
        }

    private companion object {
        const val CHALLENGE_BYTES = 32
        const val MAX_SIGNATURE_BYTES = 512
        const val PAIRING_RESPONSE_TIMEOUT_MILLIS = 65_000
        const val MAX_PUBLIC_KEY_LENGTH = 4096
        const val MIN_RSA_BITS = 2048
        const val MAX_RSA_BITS = 4096
        const val MAX_TOKEN_LENGTH = 64
    }
}
