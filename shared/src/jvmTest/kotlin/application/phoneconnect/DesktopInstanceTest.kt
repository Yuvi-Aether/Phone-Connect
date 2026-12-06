package application.phoneconnect

import application.phoneconnect.connection.DesktopInstance
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.fail

class DesktopInstanceTest {
    @Test
    fun storageRemainsLockedUntilTheOwnerCloses() {
        val directory = Files.createTempDirectory("phone-connect-instance-").toFile()
        try {
            val preferences = directory.resolve("preferences.properties").apply { writeText("theme=Dark") }
            DesktopInstance.acquire(directory).use {
                assertFailsWith<IllegalStateException> {
                    DesktopInstance.acquire(directory).use { fail("A second instance opened device storage") }
                }
                assertEquals("theme=Dark", preferences.readText())
            }
            DesktopInstance.acquire(directory).use { assertEquals("theme=Dark", preferences.readText()) }
        } finally {
            directory.listFiles().orEmpty().forEach { check(it.delete()) }
            check(directory.delete())
        }
    }
}
