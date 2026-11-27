package application.phoneconnect.model

enum class DevicePlatform { Android, Windows }

data class DeviceIdentity(
    val id: String,
    val name: String,
    val platform: DevicePlatform,
) {
    init {
        require(DEVICE_ID.matches(id)) { "Invalid device ID" }
        require(name.isNotBlank() && name.length <= 64 && name.none { it.isISOControl() }) {
            "Use a device name between 1 and 64 characters"
        }
    }

    companion object {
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
        require(
            parts.size == 4 &&
                parts.all {
                    it.isNotEmpty() && it.all(Char::isDigit) && it.toIntOrNull() in 0..255 && (
                        it.length == 1 ||
                            !it.startsWith(
                                '0',
                            )
                    )
                },
        ) { "Use an IPv4 LAN address" }
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        require(
            a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) || a == 127,
        ) { "Only local network addresses are allowed" }
        require(port in 1..65535) { "Invalid connection port" }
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

enum class ConnectionMethod { LocalNetwork }

enum class ConnectionStatus { Connecting, Connected, Disconnected }

data class ConnectionState(
    val deviceId: String,
    val status: ConnectionStatus,
    val method: ConnectionMethod = ConnectionMethod.LocalNetwork,
    val detail: String = "",
)
