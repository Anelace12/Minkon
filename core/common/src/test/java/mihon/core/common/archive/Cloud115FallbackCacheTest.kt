package mihon.core.common.archive

import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class Cloud115FallbackCacheTest {
    @TempDir lateinit var directory: File

    private fun source(progress: (Float) -> Unit = {}) = Cloud115RandomAccessSource(
        pickCode = "fixture",
        fileName = "book.rar",
        chapterUrl = "115://test/0/fixture/book.rar",
        userAgent = "test",
        resolve = { error("Unexpected network request") },
        onProgress = progress,
    )

    private fun body(text: String, size: Long = text.length.toLong()) = object : ResponseBody() {
        private val data = Buffer().writeUtf8(text)
        override fun contentType(): MediaType? = null
        override fun contentLength() = size
        override fun source() = data
    }

    @Test
    fun overlappingCoverAndReaderWritesKeepBothStagingFilesIndependent() {
        val file = directory.resolve("cloud115_test.rar").apply { writeText("previous") }
        // Pause the reader between its last write and publication while the cover finishes.
        source { progress ->
            if (progress == 1f) {
                source { coverProgress ->
                    if (coverProgress == 1f) {
                        assertEquals(2, directory.listFiles()?.count { it.extension == "part" })
                        assertEquals("previous", file.readText())
                    }
                }.use { cover -> cover.writeFallback(file, body("cover"), 5) }
                assertEquals("cover", file.readText())
            }
        }.use { reader -> reader.writeFallback(file, body("reader"), 6) }
        assertEquals("reader", file.readText())
        assertEquals(listOf(file), directory.listFiles()?.toList())
    }

    @Test
    fun closingAfterTheFinalChunkPreservesTheConcurrentWritersCompleteFile() {
        val file = directory.resolve("cloud115_test.rar")
        lateinit var reader: Cloud115RandomAccessSource
        reader = source { progress ->
            if (progress == 1f) {
                source().use { cover -> cover.writeFallback(file, body("complete", -1), -1) }
                reader.close()
            }
        }
        assertThrows(IOException::class.java) { reader.writeFallback(file, body("cancelled"), 9) }
        assertEquals("complete", file.readText())
        assertEquals(listOf(file), directory.listFiles()?.toList())
    }

    @Test
    fun shortAndEmptyResponsesLeaveThePreviousFileAvailableForRetry() {
        val file = directory.resolve("cloud115_test.rar").apply { writeText("previous") }
        source().use { reader ->
            for (response in listOf(body("ab", 3), body("", -1))) {
                assertThrows(IOException::class.java) { reader.writeFallback(file, response, -1) }
                assertEquals("previous", file.readText())
                assertEquals(listOf(file), directory.listFiles()?.toList())
            }
            reader.writeFallback(file, body("retry"), 5)
        }
        assertEquals("retry", file.readText())
    }
}
