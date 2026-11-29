package application.phoneconnect.files.transport

import application.phoneconnect.files.FileDetails

internal const val CHUNK = 64 * 1024
internal const val FLUSH_BYTES = 512 * 1024
internal const val FLUSH_NANOS = 25_000_000L
internal const val PROGRESS_SAMPLE_MILLIS = 250L
internal const val MAX_BATCH_FILES = 1000
internal const val MAX_FILE_NAME_LENGTH = 200
internal const val FILE_ID_LENGTH = 36

internal class FileTransferCancelled : Exception()

private val illegal = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

internal fun validBatch(files: List<FileDetails>): Boolean =
    files.size in 2..MAX_BATCH_FILES && files.all { validName(it.name) && it.size >= 0 } &&
        runCatching { files.fold(0L) { total, file -> Math.addExact(total, file.size) } }.isSuccess

internal fun validName(name: String) =
    name.isNotBlank() && name.length <= MAX_FILE_NAME_LENGTH && !name.endsWith('.') && !name.endsWith(' ') &&
        name.none { it in illegal || it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
