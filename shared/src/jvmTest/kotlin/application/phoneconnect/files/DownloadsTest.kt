package application.phoneconnect.files

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class DownloadsTest {
    @Test
    fun reservedWindowsNamesAreEscapedRegardlessOfLocale() {
        val directory = Files.createTempDirectory("phone-connect-download-test").toFile()
        val originalHome = System.getProperty("user.home")
        val originalLocale = Locale.getDefault()
        try {
            System.setProperty("user.home", directory.path)
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val source = File(directory, "incoming.part").apply { writeText("Reserved name") }
            val saved = File(saveDownload(source, "conin$.txt"))
            assertEquals("_conin$.txt", saved.name)
            assertEquals("Reserved name", saved.readText())
        } finally {
            Locale.setDefault(originalLocale)
            System.setProperty("user.home", originalHome)
            val temporaryRoot = Path.of(System.getProperty("java.io.tmpdir")).toRealPath()
            check(directory.toPath().toRealPath().startsWith(temporaryRoot))
            directory.deleteRecursively()
        }
    }
}
