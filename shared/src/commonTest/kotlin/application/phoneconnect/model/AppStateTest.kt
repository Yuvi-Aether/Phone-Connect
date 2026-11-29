package application.phoneconnect.model

import kotlin.test.Test
import kotlin.test.assertEquals

class AppStateTest {
    @Test
    fun reconnectUpdatesOnlyThatDeviceAndPreservesThePreviousSnapshot() {
        val phone = DeviceIdentity("f9cc9b80-3ab5-4b20-94d1-d536677000a4", "Phone", DevicePlatform.Android)
        val disconnected = ConnectionState("first-pc", ConnectionStatus.Disconnected)
        val otherConnection = ConnectionState("second-pc", ConnectionStatus.Connected)
        val before =
            AppState(
                device = phone,
                connections = listOf(disconnected, otherConnection),
                message = "Saved message",
            )

        val after = before.withConnection("first-pc", ConnectionStatus.Connecting, "Reconnecting")

        assertEquals(listOf(disconnected, otherConnection), before.connections)
        assertEquals(
            listOf(otherConnection, ConnectionState("first-pc", ConnectionStatus.Connecting, "Reconnecting")),
            after.connections,
        )
        assertEquals(before.copy(connections = after.connections), after)
    }
}
