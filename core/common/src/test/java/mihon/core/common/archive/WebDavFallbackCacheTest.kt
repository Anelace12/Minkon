package mihon.core.common.archive

import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

class WebDavFallbackCacheTest {
    @TempDir lateinit var directory: File

    private fun body(text: String, size: Long = text.length.toLong()) = object : ResponseBody() {
        private val data = Buffer().writeUtf8(text)
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = size
        override fun source() = data
    }

    private fun source(progress: (Float) -> Unit = {}) =
        WebDavRandomAccessSource("https://cache.invalid/book.cbz", connectionId = "owner", onProgress = progress)

    @Test
    fun sameUrlUsesIndependentFilesPerConnectionAndUsernameWithoutClaimingOldCopies() {
        val url = "https://cache.invalid/folder/series.rar"
        val legacy = directory.resolve("webdav_" + "%08x".format(url.hashCode()) + ".rar")
        legacy.writeText("unowned")
        fun file(id: String, user: String?, password: String? = null) =
            WebDavRandomAccessSource(url, id, user, password).use { it.fallbackFile(directory) }

        val first = file("owner-one", "reader", "secret")
        assertFalse(first.exists())
        assertTrue(first.name.matches(Regex("webdav_v2_[0-9a-f]{64}\\.bin")))
        first.writeText("first")
        val second = file("owner-two", "reader", "secret")
        assertFalse(second.exists())
        second.writeText("second")
        assertEquals("first", file("owner-one", "reader", "rotated").readText())
        assertEquals("second", file("owner-two", "reader").readText())
        assertFalse(file("owner-one", "another").exists())
        assertNotEquals(file("owner-one", null), file("owner-two", null))
        assertEquals("unowned", legacy.readText())
    }

    @Test
    fun readerKeysAreStableAfterUrlNormalizationAndSeparateFormerHashCodeCollisions() {
        val first = "https://cache.invalid/Aa.cbz"
        val second = "https://cache.invalid/BB.cbz"
        assertEquals(first.hashCode(), second.hashCode())
        fun key(url: String) = WebDavRandomAccessSource(url, "owner", "reader").use { it.cacheKey }
        assertNotEquals(key(first), key(second))
        assertEquals(key(first), key("https://CACHE.invalid:443/Aa.cbz"))
        assertEquals(key(first), WebDavRandomAccessSource.cacheIdentity("owner", "reader", first))
        assertThrows(IllegalArgumentException::class.java) { WebDavRandomAccessSource(first, " ") }
    }

    @Test
    fun truncatedAndEmptyBodiesPreserveTheOldCopyAndAllowRetryWithAStaleHeadLength() {
        val target = directory.resolve("book").apply { writeText("original") }
        source().use { reader ->
            for (response in listOf(body("ab", 3), body("ab", 1), body("", -1))) {
                assertThrows(IOException::class.java) { reader.writeFallback(target, response, 2) }
                assertEquals("original", target.readText())
                assertEquals(listOf(target), directory.listFiles()?.toList())
            }
            reader.writeFallback(target, body("new"), 999)
        }
        assertEquals("new", target.readText())
        assertEquals(listOf(target), directory.listFiles()?.toList())
    }

    @Test
    fun cancellationNeverRemovesAnOverlappingWritersSuccessfulReplacement() {
        val target = directory.resolve("book").apply { writeText("original") }
        val cancelled = CancellationException("reader closed")
        source { progress ->
            if (progress > 0f) {
                assertEquals("original", target.readText())
                source().use { other -> other.writeFallback(target, body("complete", -1), -1) }
                assertEquals(1, directory.listFiles()?.count { it.extension == "part" })
                throw cancelled
            }
        }.use { reader ->
            assertSame(cancelled, assertThrows(CancellationException::class.java) {
                reader.writeFallback(target, body("aborted"), 7)
            })
        }
        assertEquals("complete", target.readText())
        assertEquals(listOf(target), directory.listFiles()?.toList())
    }

    @Test
    fun closeBeforePublishingLeavesThePreviousFileAlone() {
        val target = directory.resolve("book").apply { writeText("original") }
        lateinit var reader: WebDavRandomAccessSource
        reader = source { if (it > 0f) reader.close() }
        assertThrows(IOException::class.java) { reader.writeFallback(target, body("new"), 3) }
        assertEquals("original", target.readText())
        assertEquals(listOf(target), directory.listFiles()?.toList())
    }

    @Test
    fun failedMoveCleansOnlyTheWritersTemporaryFile() {
        val target = directory.resolve("book").apply { mkdir() }
        val sentinel = target.resolve("keep").apply { writeText("original") }
        assertThrows(IOException::class.java) {
            writeArchiveCacheFile(target, 1) { it.write(1) }
        }
        assertEquals("original", sentinel.readText())
        assertEquals(listOf(target), directory.listFiles()?.toList())
    }
}
