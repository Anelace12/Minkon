package mihon.core.common.archive

import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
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
        WebDavRandomAccessSource("https://cache.invalid/book.cbz", onProgress = progress)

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
