package application.phoneconnect.gamepad

internal const val GAMEPAD_UPDATE_HZ = 250

data class GamepadUdpStatus(
    val targetHz: Int = GAMEPAD_UPDATE_HZ,
    val receivedHz: Int? = null,
)
