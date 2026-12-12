package mihon.core.common.archive

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Each writer owns its staging file. Failed writes must never truncate an existing cache hit. */
fun writeArchiveCacheFile(target: File, expectedBytes: Long, write: (OutputStream) -> Unit) {
    val directory = requireNotNull(target.parentFile)
    val part = File.createTempFile("cache-", ".part", directory)
    try {
        part.outputStream().use(write)
        val size = part.length()
        if (size == 0L || (expectedBytes >= 0 && size != expectedBytes)) {
            throw IOException("Incomplete archive cache file")
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        part.delete()
    }
}
