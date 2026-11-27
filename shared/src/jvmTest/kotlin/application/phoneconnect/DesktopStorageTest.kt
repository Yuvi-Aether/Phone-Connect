package application.phoneconnect

import application.phoneconnect.connection.protectDesktopDirectory
import java.nio.file.Files
import java.nio.file.attribute.AclFileAttributeView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopStorageTest {
    @Test
    fun directoryAccessUsesActualWindowsOwnerWithStaleJavaUserName() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val directory = Files.createTempDirectory("phone-connect-owner-test").toFile()
        val originalUserName = System.getProperty("user.name")
        try {
            val owner = Files.getOwner(directory.toPath())
            System.setProperty("user.name", "not-the-current-windows-account")
            protectDesktopDirectory(directory)
            val acl =
                Files.getFileAttributeView(directory.toPath(), AclFileAttributeView::class.java).acl
            assertEquals(owner, acl.single().principal())
            val file = java.io.File(directory, "state.txt")
            file.writeText("Owner can save device state")
            assertTrue(file.readText().contains("Owner can save"))
        } finally {
            System.setProperty("user.name", originalUserName)
            directory.deleteRecursively()
        }
    }
}
