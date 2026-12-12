package app.mihonsy.komga.data.remote

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class CacheInventoryTest {
    @TempDir
    lateinit var base: File

    private fun file(name: String, size: Int = 1): File = File(base, name).apply {
        parentFile!!.mkdirs()
        writeBytes(ByteArray(size))
    }

    @Test
    fun remoteMeasurementAndClearUseTheSameFilesAndKeepActiveWriters() {
        val roots = CacheInventory.remoteRoots(base)
        val keep = listOf(
            "remote_pages/book/.meta", "remote_pages/book/next.part", "remote_pdf/copy.part",
            "webdav_fallback/inflight.part", "cloud115_fallback/reading.tmp",
            "komga_covers/preview", "remote_mobi/pages_1/first", "download/only.cbz",
        ).map { file(it) }
        val cached = listOf(
            file("remote_pages/book/one", 4), file("webdav_fallback/book.cbz", 1),
            file("cloud115_fallback/book.rar", 2), file("remote_pdf/remote.pdf", 8),
        )
        val before = CacheInventory.scan(roots)
        assertTrue(before.complete)
        assertEquals(15L, before.bytes)
        assertEquals(15L, before.remove())
        assertEquals(0L, CacheInventory.scan(roots).bytes)
        assertTrue(keep.all(File::isFile))
        assertTrue(cached.none(File::exists))
        assertTrue(roots.all(File::isDirectory))
    }

    @Test
    fun coverRootsIncludeBothSmbPathsWithoutFollowingSymlinks() {
        val outside = file("user/only-copy.cbz", 23)
        val link = File(base, "komiho_smb_covers/user")
        val browse = file("komiho_smb_browse_covers/one.jpg", 2)
        val cover = file("komiho_smb_covers/two.jpg", 3)
        val writing = file("komiho_smb_covers/new.tmp")
        Files.createSymbolicLink(link.toPath(), outside.parentFile!!.toPath())
        Files.createSymbolicLink(File(base, "komiho_webdav_covers").toPath(), outside.parentFile!!.toPath())
        val roots = CacheInventory.coverRoots(base, File(base, "cache"))
        assertEquals(5L, CacheInventory.scan(roots).remove())
        assertTrue(link.exists() && outside.isFile && writing.isFile)
        assertFalse(browse.exists() || cover.exists())
    }

    @Test
    fun oldCoverWorkFilesAreRemovableWithoutTouchingActiveCoversOriginalsOrReaderPages() {
        val old = listOf(
            "komiho_smb_pdf_cover/old.pdf", "komiho_webdav_pdf_cover/old.pdf",
            "komiho_webdav_mobi_cover/book.mobi", "komiho_smb_mobi_cover/pages_x/1.jpg",
            "komiho_smb_mobi_cover_browse/pages_y/2.jpg", "komiho_local_mobi_cover/old.mobi",
        ).map { file("cache/$it") }
        val keep = listOf(
            "cache/cover_work/active/source.pdf", "cache/cover_work/active/pages/1.jpg",
            "cache/remote_mobi/pages_x/1.jpg", "cache/remote_pdf/book", "files/downloads/user.mobi",
            "files/komiho_smb_pdf_cover/original.pdf", "cache/komiho_webdav_pdf_cover/legacy.tmp",
        ).map { file(it) }
        val roots = CacheInventory.coverRoots(File(base, "files"), File(base, "cache"))
        val inventory = CacheInventory.scan(roots)
        assertEquals(6L, inventory.bytes)
        assertEquals(6L, inventory.remove())
        assertTrue(old.none(File::exists))
        assertTrue(keep.all(File::isFile))
    }

    @Test
    fun changedAndVanishedFilesDoNotInflateFreedBytes() {
        val roots = CacheInventory.remoteRoots(base)
        val previous = file("remote_pages/b/one", 11)
        val vanished = file("remote_pages/b/two", 14)
        file("remote_pages/b/three", 4)
        val snapshot = CacheInventory.scan(roots)
        Files.move(file("new", 11).toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertTrue(vanished.delete())
        assertEquals(4L, snapshot.remove())
        assertTrue(previous.isFile)
        assertEquals(11L, CacheInventory.scan(roots).bytes)
    }

    @Test
    fun concurrentTrimMustNotEvictANewerPageUsingAnObsoleteSize() {
        val roots = CacheInventory.remoteRoots(base)
        val old = file("remote_pages/b/previous", 7)
        val recent = file("remote_pages/b/current", 8)
        assertTrue(old.setLastModified(1000000L))
        val stale = CacheInventory.scan(roots)
        assertEquals(7L, CacheInventory.trim(roots, limit = 10L))
        assertEquals(0L, stale.remove(targetBytes = 10L))
        assertEquals(0L, CacheInventory.trim(roots, limit = 10L, target = 6L))
        assertTrue(recent.isFile)
    }

    @Test
    fun trimmingHonorsTheTargetAndSkipsTemporaryAndRecentlyReadPages() {
        val roots = CacheInventory.remoteRoots(base)
        val old = file("remote_pages/b/previous", 7)
        val writing = file("remote_pages/b/page.part", 13)
        val recent = file("remote_pages/b/current", 8)
        assertTrue(old.setLastModified(1000000L))
        assertEquals(7L, CacheInventory.scan(roots).remove(targetBytes = 10L))
        assertTrue(writing.isFile && recent.isFile)
        assertFalse(old.exists())
        assertEquals(0L, CacheInventory.scan(roots).remove(targetBytes = 8L))
    }
}
