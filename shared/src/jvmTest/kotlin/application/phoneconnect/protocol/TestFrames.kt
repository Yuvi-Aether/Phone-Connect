package application.phoneconnect.protocol

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

internal fun protocolInput(write: DataOutputStream.() -> Unit): DataInputStream {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { it.write() }
    return DataInputStream(bytes.toByteArray().inputStream())
}
