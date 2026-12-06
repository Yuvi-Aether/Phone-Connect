package application.phoneconnect.files

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IncompleteDownloadsTest {
    @Test
    fun startupRemovesOnlyAbandonedDownloadFiles() {
        val directory = Files.createTempDirectory("phone-connect-download-cleanup-").toFile()
        try {
            val partial = directory.resolve("session.incoming-123.part").apply { writeText("partial") }
            val legacy = directory.resolve("incoming-456.part").apply { writeText("partial") }
            val identity = directory.resolve("identity.properties").apply { writeText("keep identity") }
            val other = directory.resolve("other.part").apply { writeText("keep other data") }
            val folder = directory.resolve("incoming-folder.part").apply { check(mkdir()) }
            clearIncompleteDownloads(directory)
            assertFalse(partial.exists())
            assertFalse(legacy.exists())
            assertEquals("keep identity", identity.readText())
            assertEquals("keep other data", other.readText())
            assertTrue(folder.isDirectory)
        } finally {
            directory.listFiles().orEmpty().forEach { check(it.delete()) }
            check(directory.delete())
        }
    }
}
