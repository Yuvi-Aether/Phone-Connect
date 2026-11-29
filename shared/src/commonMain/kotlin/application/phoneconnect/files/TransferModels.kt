package application.phoneconnect.files

import application.phoneconnect.model.DeviceIdentity

data class FileDetails(
    val name: String,
    val size: Long,
)

data class IncomingFile(
    val id: String,
    val sender: DeviceIdentity,
    val name: String,
    val size: Long,
    val files: List<FileDetails> = emptyList(),
)

enum class TransferStatus { Queued, InProgress, Saving, Completed, Failed, Cancelled }

enum class TransferDirection { Sending, Receiving }

data class TransferRequest(
    val id: String,
    val recipientId: String,
    val fileName: String,
    val sizeBytes: Long,
) {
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
        get() =
            if (status == TransferStatus.InProgress && bytesPerSecond > 0) {
                kotlin.math
                    .ceil((request.sizeBytes - bytesTransferred).toDouble() / bytesPerSecond)
                    .toLong()
            } else {
                null
            }
    val isActive: Boolean
        get() =
            status == TransferStatus.Queued || status == TransferStatus.InProgress ||
                status == TransferStatus.Saving
    val canCancel: Boolean
        get() = status == TransferStatus.Queued || status == TransferStatus.InProgress
    val fraction: Float
        get() =
            if (request.sizeBytes == 0L) {
                if (status == TransferStatus.Completed || status == TransferStatus.Saving) 1f else 0f
            } else {
                (bytesTransferred.toDouble() / request.sizeBytes).toFloat()
            }
}
