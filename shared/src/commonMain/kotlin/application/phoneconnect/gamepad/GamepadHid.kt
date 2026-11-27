package application.phoneconnect.gamepad

import kotlin.math.roundToInt

private const val HIGH_BUTTONS_MASK = 0x03
private const val STICK_MAX = 127
private const val TRIGGER_MAX = 255

object GamepadHid {
    fun descriptor(): ByteArray =
        (
            // General desktop game pad application collection.
            "05010905A101" +
                // Buttons 1–10 occupy two bytes, with six padding bits.
                "05091901290A150025017501950A8102750695018103" +
                // Hat directions are 0–7. The HID null state is 8 (center).
                "05010939150025073500463B01651475049501814275049501810365004500" +
                // Four centered axes (X, Y, Rx, Ry).
                "09300931093309341581257F750895048102" +
                // Independent unsigned Z and Rz triggers, then end of collection.
                "09320935150026FF00750895028102C0"
        ).hexToByteArray()

    fun report(state: GamepadState): ByteArray =
        byteArrayOf(
            state.buttons.toByte(),
            ((state.buttons shr Byte.SIZE_BITS) and HIGH_BUTTONS_MASK).toByte(),
            state.dpad.ordinal.toByte(),
            state.left.x.axisByte(),
            state.left.y.axisByte(),
            state.right.x.axisByte(),
            state.right.y.axisByte(),
            state.leftTrigger.triggerByte(),
            state.rightTrigger.triggerByte(),
        )
}

private fun Float.axisByte() = (coerceIn(-1f, 1f) * STICK_MAX).roundToInt().toByte()

private fun Float.triggerByte() = (coerceIn(0f, 1f) * TRIGGER_MAX).roundToInt().toByte()
