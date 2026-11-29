package application.phoneconnect.model

enum class DevicePlatform { Android, Windows }

data class DeviceIdentity(
    val id: String,
    val name: String,
    val platform: DevicePlatform,
) {
    init {
        require(DEVICE_ID.matches(id)) { "Invalid device ID" }
        require(name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name.none { it.isISOControl() }) {
            "Use a device name between 1 and 64 characters"
        }
    }

    companion object {
        const val MAX_NAME_LENGTH = 64
        const val DISPLAY_ID_LENGTH = 8

        private val DEVICE_ID =
            Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }
}

data class Endpoint(
    val host: String,
    val port: Int,
) {
    init {
        val parts = host.split('.')
        require(parts.size == IPV4_PART_COUNT && parts.all(::isIpv4Octet)) { "Use an IPv4 LAN address" }
        require(parts[1].toInt() in (localNetworks[parts[0].toInt()] ?: IntRange.EMPTY)) {
            "Only local network addresses are allowed"
        }
        require(port in 1..MAX_PORT) { "Invalid connection port" }
    }

    companion object {
        const val MAX_HOST_LENGTH = 15
        private const val IPV4_PART_COUNT = 4
        private const val MAX_OCTET = 255
        private const val MAX_PORT = 65535
        private val localNetworks =
            mapOf(
                10 to 0..MAX_OCTET,
                172 to 16..31,
                192 to 168..168,
                169 to 254..254,
                127 to 0..MAX_OCTET,
            )

        private fun isIpv4Octet(part: String): Boolean {
            val digits = part.isNotEmpty() && part.all(Char::isDigit)
            val conventional = part.length == 1 || !part.startsWith('0')
            return digits && conventional && part.toIntOrNull() in 0..MAX_OCTET
        }
    }
}

data class TrustedDevice(
    val identity: DeviceIdentity,
    val publicKey: String,
    val certificateFingerprint: String?,
    val endpoint: Endpoint?,
    val pairedAtEpochMillis: Long,
    val alwaysAllowControl: Boolean = false,
    val alwaysAllowGamepad: Boolean = false,
)

enum class ConnectionStatus { Connecting, Connected, Disconnected }

data class ConnectionState(
    val deviceId: String,
    val status: ConnectionStatus,
    val detail: String = "",
)
