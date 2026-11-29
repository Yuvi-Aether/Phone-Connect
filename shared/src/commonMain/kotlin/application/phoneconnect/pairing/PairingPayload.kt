package application.phoneconnect.pairing

import application.phoneconnect.model.DeviceIdentity
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.model.Endpoint
import kotlin.io.encoding.Base64

/** The QR contains only a one-use invitation and the public TLS certificate fingerprint. */
data class PairingPayload(
    val device: DeviceIdentity,
    val endpoint: Endpoint,
    val certificateFingerprint: String,
    val token: String,
    val expiresAtEpochMillis: Long,
) {
    init {
        require(device.platform == DevicePlatform.Windows)
        require(HEX_256.matches(certificateFingerprint)) { "Invalid certificate fingerprint" }
        require(HEX_256.matches(token)) { "Invalid pairing token" }
    }

    fun validateTime(nowEpochMillis: Long) {
        require(expiresAtEpochMillis > nowEpochMillis) { "Pairing code expired. Generate a new code on the PC." }
        require(expiresAtEpochMillis - nowEpochMillis <= MAX_LIFETIME_MILLIS) {
            "Invalid pairing expiry. Check both device clocks."
        }
    }

    fun encode(): String =
        "phoneconnect://pair?v=1&host=${endpoint.host}&port=${endpoint.port}" + "&id=${device.id}&name=${
            Base64.UrlSafe.encode(device.name.encodeToByteArray())
        }" + "&fingerprint=$certificateFingerprint&token=$token&expires=$expiresAtEpochMillis"

    companion object {
        const val MAX_LIFETIME_MILLIS = 120_000L
        private val HEX_256 = Regex("[0-9a-f]{64}")
        private val FIELDS =
            setOf("v", "host", "port", "id", "name", "fingerprint", "token", "expires")

        fun parse(
            raw: String,
            nowEpochMillis: Long,
        ): PairingPayload {
            require(raw.length <= MAX_PAIRING_PAYLOAD_LENGTH && raw.startsWith("phoneconnect://pair?")) {
                "Not a Phone Connect pairing code"
            }
            val entries =
                raw.substringAfter('?').split('&').map {
                    require('=' in it) { "Malformed pairing code" }
                    it.substringBefore('=') to it.substringAfter('=')
                }
            require(entries.size == FIELDS.size && entries.map { it.first }.toSet() == FIELDS) {
                "Malformed pairing fields"
            }
            val values = entries.toMap()
            require(values.getValue("v") == "1") { "Unsupported pairing version" }
            return PairingPayload(
                DeviceIdentity(
                    values.getValue("id"),
                    Base64.UrlSafe
                        .decode(values.getValue("name"))
                        .decodeToString(throwOnInvalidSequence = true),
                    DevicePlatform.Windows,
                ),
                Endpoint(values.getValue("host"), values.getValue("port").toInt()),
                values.getValue("fingerprint"),
                values.getValue("token"),
                values.getValue("expires").toLong(),
            ).also { it.validateTime(nowEpochMillis) }
        }
    }
}

private const val MAX_PAIRING_PAYLOAD_LENGTH = 2048
