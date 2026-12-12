package app.mihonsy.komga.data.remote

import mihon.core.common.archive.RandomAccessSource
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CancellationException

class CoverWorkTest {
    @TempDir lateinit var cache: File

    private fun assertNoWorkFiles() {
        assertTrue(cache.resolve("cover_work").listFiles()?.isEmpty() == true)
    }

    @Test
    fun overlappingRequestsKeepSeparateInputsAndExtractedPages() {
        val original = cache.resolve("remote_mobi/pages_1/original").apply {
            parentFile!!.mkdirs()
            writeText("keep")
        }
        val result = CoverWork.decode(cache, pdf = false) { first ->
            first.copyFrom("first".byteInputStream(), 5)
            first.pages.mkdirs()
            val cover = first.pages.resolve("cover.jpg").apply { writeText("first cover") }
            val other = CoverWork.decode(cache, pdf = false) { second ->
                assertNotEquals(first.directory, second.directory)
                assertFalse(second.source.exists())
                second.copyFrom("second".byteInputStream(), 0)
                second.pages.mkdirs()
                second.pages.resolve("cover.jpg").writeText("second cover")
                second.directory
            }
            assertFalse(requireNotNull(other).exists())
            assertEquals("first", first.source.readText())
            cover.readText()
        }
        assertEquals("first cover", result)
        assertEquals("keep", original.readText())
        assertNoWorkFiles()
    }

    @Test
    fun truncatedOrEmptyCopiesAreNeverDecodedOrReused() {
        for ((bytes, expected) in listOf("ab" to 3L, "abc" to 2L, "" to -1L)) {
            assertNull(CoverWork.decode(cache, pdf = true) { work ->
                work.copyFrom(bytes.byteInputStream(), expected)
                "decoded"
            })
            assertNoWorkFiles()
        }
        val result = CoverWork.decode(cache, pdf = true) { work ->
            assertFalse(work.source.exists())
            work.copyFrom("good".byteInputStream(), 4)
            work.source.readText()
        }
        assertEquals("good", result)
        assertNoWorkFiles()
    }

    @Test
    fun failureAndCancellationRemoveFallbackCopiesAndNeverFollowLinks() {
        val outside = cache.resolve("user").apply { mkdirs() }
        val original = outside.resolve("only.pdf").apply { writeText("keep") }
        val cancelled = CancellationException("closed")
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            CoverWork.decode<Unit>(cache, pdf = true) { work ->
                work.directory.resolve("webdav_fallback.pdf").writeText("fallback")
                Files.createSymbolicLink(work.pages.toPath(), outside.toPath())
                throw cancelled
            }
        })
        assertNoWorkFiles()
        assertEquals("keep", original.readText())
        assertNull(CoverWork.decode<Unit>(cache, pdf = false) { work ->
            work.pages.mkdirs()
            work.pages.resolve("one.jpg").writeText("aborted")
            throw IOException("extraction failed")
        })
        assertNoWorkFiles()
    }

    @Test
    fun rangeReadsMayReturnShortChunksButMustReachTheAdvertisedEnd() {
        val source = object : RandomAccessSource {
            override var size = 3L
            override fun read(offset: Long, length: Int): ByteArray {
                assertTrue(length in 1..(1 shl 20))
                return if (offset < 3) byteArrayOf(offset.toByte()) else byteArrayOf()
            }
            override fun close() = Unit
        }
        val bytes = CoverWork.decode(cache, pdf = true) { work ->
            work.copyFrom(source)
            work.source.readBytes()
        }
        assertArrayEquals(byteArrayOf(0, 1, 2), bytes)
        source.size = Int.MAX_VALUE.toLong() + 1
        assertNull(CoverWork.decode(cache, pdf = true) { work ->
            work.copyFrom(source)
            "decoded"
        })
        assertNoWorkFiles()
    }
}
