package app.mihonsy.komga.ui

import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class KomgaPreviewPreferenceTest {
    private val disk = mockk<DiskCache>(relaxed = true)
    private val memory = mockk<MemoryCache>(relaxed = true)
    private val images = mockk<ImageLoader>().also {
        every { it.diskCache } returns disk
        every { it.memoryCache } returns memory
    }

    @Test
    fun pastedValuesMustNotBecomeDifferentCacheLimits() {
        for (input in listOf("", "-1", "1.5", "100MB", "102401", "2147483648")) {
            assertNull(storageMegabytes(input, 102_400))
        }
        assertEquals(0, storageMegabytes("0", 102_400))
        assertEquals(102_400, storageMegabytes("102400", 102_400))
        assertEquals(1_048_576, storageMegabytes("1048576", 1_048_576))
    }

    @Test
    fun measurementNeverClearsAnEntry() {
        every { disk.size } returns 1024
        assertEquals(1024L, previewCacheBytes(false) { images })
        verify(exactly = 0) { disk.clear() }
        verify(exactly = 0) { images.memoryCache }
    }

    @Test
    fun evictsOnlyKomgaMemoryKeysAndReadsTheRemainingDiskUsage() {
        val cover = MemoryCache.Key("komga:source:cover")
        val local = MemoryCache.Key("local:cover")
        every { disk.size } returns 73
        every { memory.keys } returns setOf(cover, local)
        assertEquals(73L, previewCacheBytes(true) { images })
        verify(exactly = 1) {
            disk.clear()
            memory.remove(cover)
        }
        verify(exactly = 0) {
            memory.remove(local)
            memory.clear()
        }
    }

    @Test
    fun clearingFileCoversKeepsReadingThumbnailsDownloadsAndKomgaImages() {
        val covers = listOf("local-cover:desk", "smb-cover:v2;home", "file:///files/covers/example", "/files/covers/a")
            .map { MemoryCache.Key(it) }
        val keep = listOf("reader-thumb:book", "komga:abcd", "/files/covers.backup/a", "file:///downloads/book.jpg")
            .map { MemoryCache.Key(it) }
        every { memory.keys } returns (covers + keep).toSet()
        evictFileCovers(memory, listOf(File("/files/covers")))
        covers.forEach { verify(exactly = 1) { memory.remove(it) } }
        keep.forEach { verify(exactly = 0) { memory.remove(it) } }
    }

    @Test
    fun cacheFailuresAreNeverReportedAsAnEmptyPool() {
        every { disk.clear() } throws IOException()
        assertNull(previewCacheBytes(true) { images })
        every { images.diskCache } returns null
        assertNull(previewCacheBytes(true) { images })
        assertNull(previewCacheBytes(false) { throw IOException() })
        assertThrows(CancellationException::class.java) {
            previewCacheBytes(true) { throw CancellationException() }
        }
    }
}
