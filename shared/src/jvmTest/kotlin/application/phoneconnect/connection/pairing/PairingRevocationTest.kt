package application.phoneconnect.connection.pairing

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.Controller
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.connection.isConnected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PairingRevocationTest {
    @Test
    fun revokingOnPcClosesChannelRemovesRemoteTrustAndDeniesReconnect() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val saved = devices.phoneStore.trustedDevices().single()
            devices.pc.revoke(devices.phoneStore.id)
            awaitCondition {
                devices.pcStore.trustedDevices().isEmpty() &&
                    devices.phoneStore.trustedDevices().isEmpty()
            }
            awaitCondition { !isConnected(devices.phone) && !isConnected(devices.pc) }
            // A stale client trust record must never restore trust on the PC.
            devices.phoneStore.saveTrust(saved)
            devices.phone.connect(devices.pcStore.id)
            awaitCondition { !devices.phone.state.value.busy }
            assertFalse(isConnected(devices.phone))
            assertTrue(devices.pcStore.trustedDevices().isEmpty())
        }
    }

    @Test
    fun phoneClosedDuringPcRevocationShowsPairAgainOnNextConnect() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.phone.close()
            awaitCondition { !isConnected(devices.pc) }
            devices.pc.revoke(devices.phoneStore.id)
            awaitCondition {
                devices.pc.state.value.trustedDevices
                    .isEmpty()
            }
            assertTrue(devices.phoneStore.trustedDevices().isNotEmpty())

            devices.phone = Controller(devices.phoneStore)
            devices.phone.connect(devices.pcStore.id)
            awaitCondition { !devices.phone.state.value.busy }
            assertEquals(devices.pcStore.identity(), devices.phone.state.value.pairAgainDevice)
            assertTrue(
                devices.phone.state.value.trustedDevices
                    .isEmpty(),
            )
            assertTrue(devices.phoneStore.trustedDevices().isEmpty())
            assertEquals(null, devices.pc.state.value.incomingDevice)

            devices.phone.dismissPairAgain()
            assertEquals(null, devices.phone.state.value.pairAgainDevice)
            devices.pair()
        }
    }

    @Test
    fun offlinePcDoesNotClearSavedPairingOrPromptToPairAgain() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val saved = devices.phoneStore.trustedDevices().single()
            devices.pc.close()
            awaitCondition { !isConnected(devices.phone) }
            devices.phone.connect(devices.pcStore.id)
            awaitCondition { !devices.phone.state.value.busy }
            assertEquals(listOf(saved), devices.phone.state.value.trustedDevices)
            assertEquals(null, devices.phone.state.value.pairAgainDevice)
        }
    }

    @Test
    fun revokingOnPhoneAlsoRemovesPcTrust() {
        ConnectionFixture().use { devices ->
            devices.pair()
            devices.phone.revoke(devices.pcStore.id)
            awaitCondition {
                devices.phoneStore.trustedDevices().isEmpty() &&
                    devices.pcStore.trustedDevices().isEmpty()
            }
            awaitCondition { !isConnected(devices.pc) }
        }
    }
}
