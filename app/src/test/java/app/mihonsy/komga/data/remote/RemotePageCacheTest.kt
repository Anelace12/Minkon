package app.mihonsy.komga.data.remote

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RemotePageCacheTest {
    @TempDir lateinit var root: File

    @Test
    fun concurrentReaderAndCoverWritesPublishOnlyWholePages() {
        val pages = listOf(ByteArray(65536) { 1 }, ByteArray(32768) { 2 })
        val start = CyclicBarrier(pages.size)
        val pool = Executors.newFixedThreadPool(pages.size)
        try {
            val writes = pages.map { bytes ->
                pool.submit {
                    val cache = RemotePageCache(root, 0)
                    start.await(10, TimeUnit.SECONDS)
                    val book = requireNotNull(cache.bookDir("book"))
                    repeat(4) {
                        start.await(10, TimeUnit.SECONDS)
                        cache.put(book, "page", bytes)
                        val actual = requireNotNull(cache.get(book, "page"))
                        assertTrue(pages.any { it.contentEquals(actual) })
                    }
                }
            }
            writes.forEach { it.get(20, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        val book = root.listFiles()!!.single()
        assertEquals("book", book.resolve(".meta").readText())
        assertEquals(2, book.listFiles()!!.size)
    }

    @Test
    fun emptyReplacementAndOtherWritersPartFilesDoNotDestroyAnExistingPage() {
        val cache = RemotePageCache(root, 0)
        val book = requireNotNull(cache.bookDir("book"))
        cache.put(book, "page", byteArrayOf(1))
        val page = book.listFiles()!!.single { it.name != ".meta" }
        val part = book.resolve(page.name + ".part").apply { writeText("in progress") }
        cache.put(book, "page", byteArrayOf())
        assertArrayEquals(byteArrayOf(1), cache.get(book, "page"))
        cache.put(book, "page", byteArrayOf(2))
        assertArrayEquals(byteArrayOf(2), cache.get(book, "page"))
        assertEquals("in progress", part.readText())
    }

    @Test
    fun missingOrMismatchedMetadataCannotClaimOrDeleteUnidentifiedPages() {
        val cache = RemotePageCache(root, 0)
        val book = requireNotNull(cache.bookDir("book"))
        cache.put(book, "page", byteArrayOf(1))
        val meta = book.resolve(".meta")
        assertTrue(meta.delete())
        assertNull(cache.bookDir("book"))
        meta.writeText("different book")
        assertNull(cache.bookDir("book"))
        assertEquals("different book", meta.readText())
        meta.writeText("book")
        assertArrayEquals(byteArrayOf(1), cache.get(requireNotNull(cache.bookDir("book")), "page"))
    }
}
