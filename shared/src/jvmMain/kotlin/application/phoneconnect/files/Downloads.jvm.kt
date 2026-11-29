package application.phoneconnect.files

import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.util.Locale

internal fun saveDownload(
    temporary: File,
    name: String,
): String {
    val directory = File(System.getProperty("user.home"), "Downloads/Phone Connect").toPath()
    Files.createDirectories(directory)
    val extension = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, extension)
    val suffix = name.substring(extension)
    // A prefix also prevents Windows from interpreting a reserved device name as a path.
    val safeStem =
        if (stem.substringBefore('.').uppercase(Locale.ROOT) in WINDOWS_DEVICE_NAMES) "_$stem" else stem
    for (index in 0 until MAX_DOWNLOAD_NAME_ATTEMPTS) {
        val target =
            directory.resolve(if (index == 0) "$safeStem$suffix" else "$safeStem ($index)$suffix")
        try {
            Files.move(temporary.toPath(), target)
            return target.toString()
        } catch (_: FileAlreadyExistsException) {
            continue
        }
    }
    error("Too many files with the same name")
}

private val WINDOWS_DEVICE_NAMES =
    setOf(
        "CON",
        "PRN",
        "AUX",
        "NUL",
        "CONIN$",
        "CONOUT$",
    ) + ('1'..'9').map { "COM$it" } + ('1'..'9').map { "LPT$it" } +
        listOf(
            '¹',
            '²',
            '³',
        ).flatMap { listOf("COM$it", "LPT$it") }

private const val MAX_DOWNLOAD_NAME_ATTEMPTS = 1000
