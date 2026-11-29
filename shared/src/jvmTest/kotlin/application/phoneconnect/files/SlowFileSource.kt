package application.phoneconnect.files

import java.io.ByteArrayInputStream
import java.io.InputStream

internal class SlowFileSource(
    private val bytes: ByteArray,
) {
    fun open(): InputStream =
        object : ByteArrayInputStream(bytes) {
            override fun read(
                buffer: ByteArray,
                offset: Int,
                length: Int,
            ): Int {
                Thread.sleep(READ_DELAY_MILLIS)
                return super.read(buffer, offset, minOf(length, READ_CHUNK_BYTES))
            }
        }

    private companion object {
        const val READ_DELAY_MILLIS = 15L
        const val READ_CHUNK_BYTES = 16 * 1024
    }
}
