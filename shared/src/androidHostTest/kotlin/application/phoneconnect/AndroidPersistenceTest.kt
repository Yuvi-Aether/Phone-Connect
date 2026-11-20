package application.phoneconnect

import application.phoneconnect.model.DevicePlatform
import application.phoneconnect.security.InstallationStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidPersistenceTest {
    @Test
    fun androidStorePreservesDeviceIdentityAcrossLaunches() {
        val directory = Files.createTempDirectory("phone-connect-android").toFile()
        try {
            val original = InstallationStore(directory, DevicePlatform.Android, "Phone")
            original.rename("My Android")
            val restored = InstallationStore(directory, DevicePlatform.Android, "Ignored")
            assertEquals(original.identity(), restored.identity())
            assertEquals(original.keys.private, restored.keys.private)
        } finally {
            directory.deleteRecursively()
        }
    }
}
