package application.phoneconnect

import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.control.MirroringProfile
import application.phoneconnect.security.InstallationStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidPersistenceTest {
    @Test
    fun androidStorePreservesDeviceIdentityAcrossLaunches() {
        val directory = Files.createTempDirectory("phone-connect-android").toFile()
        try {
            val original = InstallationStore(directory, DevicePlatform.Android, "Phone")
            original.rename("My Android")
            assertTrue(original.autoCopyClipboard())
            original.setAutoCopyClipboard(false)
            assertEquals(MirroringProfile.Balanced, original.mirroringProfile())
            original.setMirroringProfile(MirroringProfile.LowLatency)
            val restored = InstallationStore(directory, DevicePlatform.Android, "Ignored")
            assertEquals(original.identity(), restored.identity())
            assertEquals(original.keys.private, restored.keys.private)
            assertFalse(restored.autoCopyClipboard())
            assertEquals(MirroringProfile.LowLatency, restored.mirroringProfile())
            restored.setAutoCopyClipboard(true)
            assertTrue(InstallationStore(directory, DevicePlatform.Android, "Ignored").autoCopyClipboard())
        } finally {
            directory.deleteRecursively()
        }
    }
}
