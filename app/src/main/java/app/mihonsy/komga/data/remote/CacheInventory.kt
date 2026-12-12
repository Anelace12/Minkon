package app.mihonsy.komga.data.remote

import app.mihonsy.komga.data.cloud115.Cloud115CoverCache
import app.mihonsy.komga.data.smb.SmbCoverCache
import app.mihonsy.komga.data.webdav.WebDavCoverCache
import eu.kanade.tachiyomi.data.coil.LocalCoverFetcher
import eu.kanade.tachiyomi.data.coil.SmbCoverFetcher
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Only completed cache files. Never traverse links, discard a writer's staging file,
 * remove a page directory or erase the metadata used to identify its book. */
internal class CacheInventory private constructor(
    private val files: List<Entry>,
    val complete: Boolean,
) {
    val bytes = files.sumOf { it.attributes.size() }

    private class Entry(val root: Path, val path: Path, val attributes: BasicFileAttributes) {
        fun deleteIfUnchanged(): Boolean {
            // The directory or its contents may have been replaced since enumeration.
            var dir = path.parent
            while (dir != null && dir.startsWith(root)) {
                if (Files.isSymbolicLink(dir)) return false
                dir = dir.parent
            }
            val current = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!current.isRegularFile || current.size() != attributes.size() ||
                current.fileKey() != attributes.fileKey() || current.lastModifiedTime() != attributes.lastModifiedTime()
            ) return false
            return Files.deleteIfExists(path)
        }
    }

    /** No target means an explicit clear, including completed zero-byte entries. */
    fun remove(targetBytes: Long? = null): Long {
        var freed = 0L
        val candidates = if (targetBytes == null) files else files.sortedBy { it.attributes.lastModifiedTime() }
        for (file in candidates) {
            if (targetBytes != null && bytes - freed <= targetBytes) break
            val removed = try {
                file.deleteIfUnchanged()
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            // A stale count can evict recently read pages after a concurrent removal.
            // Leave the next budget check to measure again. Explicit clears can continue.
            if (!removed && targetBytes != null) break
            if (removed) freed += file.attributes.size()
        }
        return freed
    }

    companion object {
        // Startup and the page writer share remote_pages. Serialize the measurement
        // with eviction so the second budget check sees what the first one removed.
        @Synchronized
        fun trim(roots: List<File>, limit: Long, target: Long = limit): Long {
            val inventory = scan(roots)
            if (!inventory.complete || inventory.bytes <= limit) return 0L
            return inventory.remove(target)
        }

        fun remoteRoots(cacheDir: File): List<File> =
            listOf("webdav_fallback", "cloud115_fallback", "remote_pages", "remote_pdf").map { File(cacheDir, it) }

        fun coverRoots(filesDir: File, cacheDir: File): List<File> = listOf(
            LocalCoverFetcher.DIR,
            SmbCoverCache.DIR,
            SmbCoverFetcher.BROWSE_DIR,
            WebDavCoverCache.DIR,
            Cloud115CoverCache.DIR,
        ).map { File(filesDir, it) } + legacyCoverRoots(cacheDir)

        // Previous versions sometimes kept full temporary books and extracted
        // pages after generating a thumbnail. These paths have no current writers.
        // Never include the new cover workspace or the reader's own page cache.
        private fun legacyCoverRoots(cacheDir: File) = listOf(
            "komiho_webdav_pdf_cover", "komiho_smb_pdf_cover",
            "komiho_webdav_mobi_cover", "komiho_smb_mobi_cover",
            "komiho_smb_mobi_cover_browse", "komiho_local_mobi_cover",
        ).map { File(cacheDir, it) }

        fun scan(roots: List<File>): CacheInventory {
            val files = mutableListOf<Entry>()
            var complete = true
            for (directory in roots.distinct()) {
                val root = directory.toPath()
                try {
                    Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            val name = file.fileName.toString()
                            if (file != root && attrs.isRegularFile && name != ".meta" &&
                                !name.endsWith(".part") && !name.endsWith(".tmp")
                            ) files.add(Entry(root, file, attrs))
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                            if (exc !is NoSuchFileException) complete = false
                            return FileVisitResult.CONTINUE
                        }
                    })
                } catch (_: IOException) {
                    complete = false
                } catch (_: SecurityException) {
                    complete = false
                }
            }
            return CacheInventory(files, complete)
        }
    }
}
