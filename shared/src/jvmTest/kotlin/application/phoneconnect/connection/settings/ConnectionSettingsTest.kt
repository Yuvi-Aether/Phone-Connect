package application.phoneconnect.connection.settings

import application.phoneconnect.connection.ConnectionFixture
import application.phoneconnect.connection.awaitCondition
import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.pairing.ThemePreference
import application.phoneconnect.security.InstallationStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectionSettingsTest {
    @Test
    fun settingsDoNotBlockTheCallerAndSaveInRequestOrder() {
        ConnectionFixture().use { devices ->
            val returned = CountDownLatch(1)
            val caller =
                Thread {
                    devices.phone.setTheme(ThemePreference.Dark)
                    devices.phone.setTheme(ThemePreference.Light)
                    devices.phone.setTheme(ThemePreference.System)
                    devices.phone.rename("Saved after the toggles")
                    returned.countDown()
                }
            synchronized(devices.phoneStore) {
                caller.start()
                assertTrue(
                    returned.await(2, TimeUnit.SECONDS),
                    "Settings must return while disk storage is busy",
                )
                assertEquals("Test phone", devices.phone.state.value.device.name)
            }
            caller.join(2000)
            awaitCondition { devices.phone.state.value.device.name == "Saved after the toggles" }
            assertEquals(ThemePreference.System, devices.phone.state.value.theme)
            val restored =
                InstallationStore(devices.phoneStore.directory, DevicePlatform.Android, "Ignored")
            assertEquals(ThemePreference.System, restored.theme)
            assertEquals("Saved after the toggles", restored.identity().name)
        }
    }

    @Test
    fun repeatingANoticeRestartsItsFiveSecondTimer() =
        runBlocking {
            ConnectionFixture().use { devices ->
                devices.pc.reportError("Repeated notice")
                delay(3000)
                devices.pc.reportError("Repeated notice")
                delay(2500)
                assertEquals("Repeated notice", devices.pc.state.value.message)
                awaitCondition { devices.pc.state.value.message == null }
            }
        }

    @Test
    fun queuedControlPermissionDoesNotApplyToAReplacementPairing() {
        ConnectionFixture().use { devices ->
            devices.pair()
            val paired = devices.pcStore.trustedDevices().single()
            synchronized(devices.pcStore) {
                devices.pc.setAlwaysAllowControl(paired.identity.id, true)
                devices.pcStore.saveTrust(paired.copy(pairedAtEpochMillis = paired.pairedAtEpochMillis + 1))
            }
            devices.pc.rename("Settings queue drained")
            awaitCondition { devices.pc.state.value.device.name == "Settings queue drained" }
            assertFalse(
                devices.pcStore
                    .trustedDevices()
                    .single()
                    .alwaysAllowControl,
            )
        }
    }
}
