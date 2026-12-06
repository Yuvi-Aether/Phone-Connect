package application.phoneconnect.files

import java.io.File

fun clearIncompleteDownloads(directory: File) {
    directory
        .listFiles()
        ?.filter {
            it.isFile && it.extension == "part" &&
                (it.name.startsWith("session.incoming-") || it.name.startsWith("incoming-"))
        }?.forEach { check(it.delete()) { "Cannot remove an interrupted download: ${it.name}" } }
}
