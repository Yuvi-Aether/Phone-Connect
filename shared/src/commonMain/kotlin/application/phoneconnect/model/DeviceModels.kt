package application.phoneconnect.model

enum class DevicePlatform { Android, Windows }

data class DeviceIdentity(val id: String, val name: String, val platform: DevicePlatform) {
    init {
        require(DEVICE_ID.matches(id)) { "Invalid device ID" }
        require(name.isNotBlank() && name.length <= 64 && name.none { it.isISOControl() }) {
            "Use a device name between 1 and 64 characters"
        }
    }

    companion object {
        private val DEVICE_ID = Regex("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")
    }
}

data class LanEndpoint(val host: String, val port: Int) {
    init {
        val parts = host.split('.')
        require(parts.size == 4 && parts.all {
            it.isNotEmpty() && it.all(Char::isDigit) && it.toIntOrNull() in 0..255 &&
                (it.length == 1 || !it.startsWith('0'))
        }) { "Use an IPv4 LAN address" }
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        require(a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254) || a == 127) { "Only local network addresses are allowed" }
        require(port in 1..65535) { "Invalid connection port" }
    }
}

data class TrustedDevice(
    val identity: DeviceIdentity,
    val publicKey: String,
    val certificateFingerprint: String?,
    val endpoint: LanEndpoint?,
    val pairedAtEpochMillis: Long,
)

enum class ConnectionMethod { LocalWifi }
enum class ConnectionStatus { Connecting, Connected, Disconnected }

data class ConnectionState(
    val deviceId: String,
    val status: ConnectionStatus,
    val method: ConnectionMethod = ConnectionMethod.LocalWifi,
    val detail: String = "",
)

enum class TransferStatus { Queued, InProgress, Saving, Completed, Failed, Cancelled }
enum class TransferDirection { Sending, Receiving }

data class TransferRequest(val id: String, val recipientId: String, val fileName: String, val sizeBytes: Long) {
    init {
        require(id.isNotBlank() && recipientId.isNotBlank())
        require(fileName.isNotBlank() && '/' !in fileName && '\\' !in fileName)
        require(sizeBytes >= 0)
    }
}

data class TransferProgress(
    val request: TransferRequest,
    val bytesTransferred: Long = 0,
    val status: TransferStatus = TransferStatus.Queued,
    val error: String? = null,
    val direction: TransferDirection = TransferDirection.Sending,
    val peer: DeviceIdentity? = null,
    val bytesPerSecond: Long = 0,
) {
    init {
        require(bytesTransferred in 0..request.sizeBytes)
        require(bytesPerSecond >= 0)
    }
    val remainingSeconds: Long?
        get() = if (status == TransferStatus.InProgress && bytesPerSecond > 0) {
            kotlin.math.ceil((request.sizeBytes - bytesTransferred).toDouble() / bytesPerSecond).toLong()
        } else null
    val isActive: Boolean
        get() = status == TransferStatus.Queued || status == TransferStatus.InProgress || status == TransferStatus.Saving
    val canCancel: Boolean
        get() = status == TransferStatus.Queued || status == TransferStatus.InProgress
    val fraction: Float
        get() = if (request.sizeBytes == 0L) {
            if (status == TransferStatus.Completed || status == TransferStatus.Saving) 1f else 0f
        } else (bytesTransferred.toDouble() / request.sizeBytes).toFloat()
}
