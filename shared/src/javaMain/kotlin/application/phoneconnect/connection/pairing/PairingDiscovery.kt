package application.phoneconnect.connection.pairing

import application.phoneconnect.model.Endpoint
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.SecureRandom

private val queryPrefix = "PhoneConnectFind1".toByteArray()
private val replyPrefix = "PhoneConnectHere1".toByteArray()
private const val DISCOVERY_NONCE_BYTES = 16
private const val DISCOVERY_MILLIS = 1400
private const val MAX_DISCOVERED_PCS = 4

internal fun servePairingDiscovery(
    socket: DatagramSocket,
    hasInvitation: () -> Boolean,
) {
    val buffer = ByteArray(queryPrefix.size + DISCOVERY_NONCE_BYTES + 1)
    while (!socket.isClosed) {
        val packet = DatagramPacket(buffer, buffer.size)
        socket.receive(packet)
        pairingReply(packet, buffer, hasInvitation)?.let { reply ->
            socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
        }
    }
}

internal fun findPairingEndpoints(
    port: Int,
    broadcastAddresses: List<InetAddress> = localBroadcasts(),
): List<Endpoint> {
    val nonce = ByteArray(DISCOVERY_NONCE_BYTES).also(SecureRandom()::nextBytes)
    val request = queryPrefix + nonce
    val expected = replyPrefix + nonce
    val endpoints = linkedSetOf<Endpoint>()
    DatagramSocket().use { socket ->
        socket.broadcast = true
        broadcastAddresses.forEach { address ->
            runCatching { socket.send(DatagramPacket(request, request.size, address, port)) }
        }
        val deadline = System.nanoTime() + DISCOVERY_MILLIS * DISCOVERY_NANOS_PER_MILLI
        var remaining = (deadline - System.nanoTime()) / DISCOVERY_NANOS_PER_MILLI
        while (endpoints.size < MAX_DISCOVERED_PCS && remaining > 0) {
            socket.soTimeout = remaining.toInt()
            val packet = DatagramPacket(ByteArray(expected.size + 1), expected.size + 1)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                break
            }
            discoveredEndpoint(packet, expected, port)?.let { endpoints.add(it) }
            remaining = (deadline - System.nanoTime()) / DISCOVERY_NANOS_PER_MILLI
        }
    }
    return endpoints.toList()
}

private fun localBroadcasts(): List<InetAddress> {
    val directed =
        runCatching {
            NetworkInterface
                .getNetworkInterfaces()
                .toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { network -> network.interfaceAddresses.mapNotNull { it.broadcast } }
        }.getOrDefault(emptyList())
    return (directed + InetAddress.getByName("255.255.255.255")).distinct()
}

private fun pairingReply(
    packet: DatagramPacket,
    buffer: ByteArray,
    hasInvitation: () -> Boolean,
): ByteArray? {
    val validQuery =
        packet.length == queryPrefix.size + DISCOVERY_NONCE_BYTES &&
            buffer.copyOfRange(0, queryPrefix.size).contentEquals(queryPrefix)
    val endpoint = packet.address.hostAddress?.let { runCatching { Endpoint(it, packet.port) }.getOrNull() }
    return if (validQuery && endpoint != null &&
        hasInvitation()
    ) {
        replyPrefix + buffer.copyOfRange(queryPrefix.size, packet.length)
    } else {
        null
    }
}

private fun discoveredEndpoint(
    packet: DatagramPacket,
    expected: ByteArray,
    port: Int,
): Endpoint? {
    val validReply =
        packet.port == port && packet.length == expected.size &&
            packet.data.copyOf(expected.size).contentEquals(expected)
    return if (validReply) {
        packet.address.hostAddress?.let { runCatching { Endpoint(it, port) }.getOrNull() }
    } else {
        null
    }
}

private const val DISCOVERY_NANOS_PER_MILLI = 1_000_000L
