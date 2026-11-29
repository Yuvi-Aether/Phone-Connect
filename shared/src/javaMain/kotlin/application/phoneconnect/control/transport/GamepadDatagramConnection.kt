package application.phoneconnect.control.transport

import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket

internal class GamepadDatagramConnection(
    connection: Socket,
) {
    val socket = DatagramSocket(InetSocketAddress(connection.localAddress, 0))

    fun close() = socket.close()
}
