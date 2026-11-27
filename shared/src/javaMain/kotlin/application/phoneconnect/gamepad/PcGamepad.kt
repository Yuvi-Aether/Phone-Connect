package application.phoneconnect.gamepad

/** A single Windows controller owned by an approved GameMode session. */
interface PcGamepad : AutoCloseable {
    fun write(report: ByteArray)
}
