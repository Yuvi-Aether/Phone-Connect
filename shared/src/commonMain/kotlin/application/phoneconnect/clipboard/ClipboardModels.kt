package application.phoneconnect.clipboard

import application.phoneconnect.model.DeviceIdentity

const val MAX_CLIPBOARD_BYTES = 1024 * 1024
const val CLIPBOARD_HISTORY_LIMIT = 5

data class ReceivedClipboard(
    val id: String,
    val sender: DeviceIdentity,
    val text: String,
)
