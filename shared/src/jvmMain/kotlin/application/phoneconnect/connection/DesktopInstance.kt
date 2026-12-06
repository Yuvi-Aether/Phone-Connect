package application.phoneconnect.connection

import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption

class DesktopInstance private constructor(
    private val channel: FileChannel,
    private val lock: FileLock,
) : AutoCloseable {
    override fun close() {
        try {
            lock.release()
        } finally {
            channel.close()
        }
    }

    companion object {
        fun acquire(directory: File = desktopStorageDirectory()): DesktopInstance {
            protectDesktopDirectory(directory)
            val channel =
                FileChannel.open(
                    directory.resolve("instance.lock").toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                )
            var acquired = false
            try {
                val lock =
                    try {
                        channel.tryLock()
                    } catch (_: OverlappingFileLockException) {
                        null
                    }
                checkNotNull(lock) { "Phone Connect is already running. Open its existing window." }
                acquired = true
                return DesktopInstance(channel, lock)
            } finally {
                if (!acquired) channel.close()
            }
        }
    }
}
