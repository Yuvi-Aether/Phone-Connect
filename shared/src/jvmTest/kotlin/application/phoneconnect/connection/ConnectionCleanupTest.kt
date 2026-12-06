package application.phoneconnect.connection

import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ConnectionCleanupTest {
    @Test
    fun staleCleanupPreservesTheReplacementSocketAndItsConnectedState() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val pc = devices.pc.runtime()
            val phone = devices.phone.runtime()
            val pcSocket = pc.sessions[devices.phoneStore.id]
            val phoneSocket = phone.sessions[devices.pcStore.id]
            (SSLContext.getDefault().socketFactory.createSocket() as SSLSocket).use { stale ->
                pc.server.removePhone(devices.phoneStore.id, stale)
                assertFalse(phone.client.finishAttempt(devices.pcStore.id, stale, Any(), false))
            }
            assertSame(pcSocket, pc.sessions[devices.phoneStore.id])
            assertSame(phoneSocket, phone.sessions[devices.pcStore.id])
            assertTrue(isConnected(devices.pc))
            assertTrue(isConnected(devices.phone))
        }
    }

    private fun Controller.runtime(): ConnectionRuntime =
        Controller::class.java
            .getDeclaredField("runtime")
            .apply { isAccessible = true }
            .get(this) as ConnectionRuntime
}
