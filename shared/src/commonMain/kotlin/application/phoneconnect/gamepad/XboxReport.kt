package application.phoneconnect.gamepad

import kotlin.math.roundToInt

internal const val XBOX_REPORT_BYTES = 12
private const val LEFT_TRIGGER = 2
private const val RIGHT_TRIGGER = 3
private const val LEFT_X = 4
private const val LEFT_Y = 6
private const val RIGHT_X = 8
private const val RIGHT_Y = 10
private const val DPAD_MASK = 0x0f
private const val GUIDE_BUTTON = 0x0400
private const val RESERVED_BUTTONS_MASK = 0x08
private const val LEGACY_RESERVED_BUTTONS_MASK = 0x0c

private val xboxButtons = intArrayOf(0x1000, 0x2000, 0x4000, 0x8000, 0x0100, 0x0200, 0x0020, 0x0010, 0x0040, 0x0080)
private val xboxDpad = intArrayOf(0x01, 0x09, 0x08, 0x0a, 0x02, 0x06, 0x04, 0x05, 0)

internal fun GamepadState.toXboxReport(includeGuide: Boolean = true): ByteArray {
    val report = ByteArray(XBOX_REPORT_BYTES)
    var mask = xboxDpad[dpad.ordinal]
    xboxButtons.forEachIndexed { index, button ->
        if (buttons and (1 shl index) != 0) mask = mask or button
    }
    if (includeGuide && pressed(GamepadControl.Guide)) mask = mask or GUIDE_BUTTON
    report.putShort(0, mask)
    report[LEFT_TRIGGER] = leftTrigger.toTrigger()
    report[RIGHT_TRIGGER] = rightTrigger.toTrigger()
    report.putShort(LEFT_X, left.x.toAxis())
    report.putShort(LEFT_Y, (-left.y).toAxis())
    report.putShort(RIGHT_X, right.x.toAxis())
    report.putShort(RIGHT_Y, (-right.y).toAxis())
    return report
}

internal fun ByteArray.isXboxReport(allowGuide: Boolean = true): Boolean {
    val reserved = if (allowGuide) RESERVED_BUTTONS_MASK else LEGACY_RESERVED_BUTTONS_MASK
    return size == XBOX_REPORT_BYTES && (this[1].toInt() and reserved) == 0 &&
        (this[0].toInt() and DPAD_MASK) in xboxDpad
}

private fun ByteArray.putShort(
    offset: Int,
    value: Int,
) {
    this[offset] = value.toByte()
    this[offset + 1] = (value shr Byte.SIZE_BITS).toByte()
}

private fun Float.toAxis(): Int {
    val scale = if (this < 0f) 32768 else 32767
    return (coerceIn(-1f, 1f) * scale).roundToInt()
}

private fun Float.toTrigger(): Byte = (coerceIn(0f, 1f) * UByte.MAX_VALUE.toInt()).roundToInt().toByte()
