package app.mihonsy.komga.data.download

import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.model.BookDto
import eu.kanade.tachiyomi.R
import mihon.core.common.archive.LocalRandomAccessSource
import mihon.core.common.archive.RemoteZipReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

class DownloadIntegrityTest {
    @Test
    fun errorsOfferLocalizedRecoveryWithoutEchoingPrivateAddressesOrPaths() {
        assertEquals(R.string.komga_invalid_download, downloadFailureReason(java.util.zip.ZipException("source.cbz")))
        assertEquals(R.string.komga_download_index_failed, downloadFailureReason(DownloadFailure(R.string.komga_download_index_failed)))
        assertEquals(R.string.komga_download_denied, downloadFailureReason(KomgaException("private", 403)))
        assertEquals(R.string.dashboard_connection_invalid, downloadFailureReason(KomgaException("private", 401)))
        assertEquals(R.string.dashboard_server_unavailable, downloadFailureReason(KomgaException("private", 503)))
        assertEquals(R.string.dashboard_server_unavailable, downloadFailureReason(java.net.SocketTimeoutException("private")))
        assertEquals(R.string.dashboard_access_lost, downloadFailureReason(SecurityException("private")))
        assertEquals(R.string.komga_download_error, downloadFailureReason(java.io.IOException("private")))
    }

    @Test
    fun validateKnownSizeAndPageCountsSeparatelyEvenOnProvidersThatDoNotReportSizes() {
        val entry = KomgaDownloadEntry("completed", "/folder/book.cbz", total = 108, pageCount = 64)
        assertTrue(entry.matchesLength(108))
        assertFalse(entry.matchesLength(107))
        assertFalse(entry.matchesLength(0))
        val document = entry.copy(path = "content://fixture/doc")
        assertTrue(document.matchesLength(0))
        assertTrue(document.matchesLength(-1))
        assertFalse(document.matchesLength(2))
        assertTrue(entry.copy(total = 0).matchesLength(45))
        assertTrue(matchesDownloadPages(entry.pageCount, 64))
        assertFalse(matchesDownloadPages(entry.pageCount, 1))
        assertFalse(matchesDownloadPages(entry.pageCount, 65))
        assertTrue(matchesDownloadPages(0, 1))
        assertFalse(matchesDownloadPages(0, 0))
    }

    @Test
    fun checksOwnerAndServerSizeIndependentlyOfHttpContentLength() {
        val old = KomgaDownloadEntry("completed", seriesId = "s")
        val book = BookDto(id = "1", name = "volume", seriesId = "s", sizeBytes = 4000L)
        assertTrue(book.matchesDownload("1", "s", old, 4000L))
        assertTrue(book.copy(sizeBytes = null).matchesDownload("1", "s", old, 4000L))
        assertFalse(book.matchesDownload("2", "s", old, 4000L))
        assertFalse(book.matchesDownload("1", "other", old, 4000L))
        assertFalse(book.matchesDownload("1", "s", old.copy(seriesId = "other"), 4000L))
        assertFalse(book.copy(deleted = true).matchesDownload("1", "s", old, 4000L))
        assertFalse(book.copy(seriesId = null).matchesDownload("1", "s", old, 4000L))
        assertFalse(book.matchesDownload("1", "s", old, 3900L))
        assertFalse(validDownloadId("../other"))
        assertFalse(validDownloadId("series_meta:1"))
    }

    @Test
    fun anUnknownPageCountCannotReplaceABookWithJustACover() {
        assertNull(expectedDownloadPages(0, true) { 0 })
        val expected = requireNotNull(expectedDownloadPages(0, true) { 64 })
        assertFalse(readableDownload(listOf("cover.png"), expected) { true })
        assertEquals(64, expectedDownloadPages(64, true) { error("Unexpected request") })
        assertEquals(0, expectedDownloadPages(0, false) { error("Unexpected request") })
    }

    @Test
    fun physicalEntriesMustMatchTheOfflineIndexEvenWhenNamesCollide(@TempDir directory: File) {
        val file = directory.resolve("book.cbz")
        ZipOutputStream(file.outputStream()).use { zip ->
            for (name in listOf("001.png", "002.png", "003.png")) {
                zip.putNextEntry(ZipEntry(name))
                val image = BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)
                if (name == "002.png") image.setRGB(0, 0, 0xffffff)
                assertTrue(ImageIO.write(image, "png", zip))
                zip.closeEntry()
            }
        }
        fun indexedNames() = RemoteZipReader(LocalRandomAccessSource(file)).use { reader ->
            reader.useEntries { files -> files.map { it.name }.toList() }
        }
        assertTrue(matchesIndex(file))
        // Both local and central headers now have two entries called 002.png.
        val bytes = file.readBytes()
        val name = "003.png".toByteArray()
        for (i in 0..bytes.size - name.size) {
            if (name.indices.all { offset -> bytes[i + offset] == name[offset] }) bytes[i + 2] = '2'.code.toByte()
        }
        file.writeBytes(bytes)
        val indexed = indexedNames()
        assertEquals(setOf("001.png", "002.png"), indexed.toSet())
        RemoteZipReader(LocalRandomAccessSource(file)).use { reader ->
            // Both remaining pages still decode. The white second page has disappeared.
            assertTrue(readableDownload(indexed, 2) { name ->
                requireNotNull(reader.getInputStream(name)).use { ImageIO.read(it).getRGB(0, 0) == -16777216 }
            })
        }
        assertFalse(matchesIndex(file))
    }

    @Test
    fun verifyPageIdentityAndDeclaredSizeEvenIfThePhysicalStreamStillDecodes(@TempDir directory: File) {
        val file = directory.resolve("pages.cbz")
        ZipOutputStream(file.outputStream()).use { zip ->
            for (page in 1..2) {
                zip.putNextEntry(ZipEntry("卷/$page.png"))
                zip.write(byteArrayOf(5, 6, page.toByte()))
                zip.closeEntry()
            }
        }
        assertTrue(matchesIndex(file))
        val bytes = file.readBytes()
        val signature = byteArrayOf(0x50, 0x4b, 1, 2)
        val entries = (0..bytes.size - signature.size).filter { start ->
            signature.indices.all { bytes[start + it] == signature[it] }
        }
        assertEquals(2, entries.size)
        val second = entries.last()
        // Same names, same compressed lengths. The second index entry points to the first page.
        file.writeBytes(bytes.clone().apply { fill(0, second + 42, second + 46) })
        assertFalse(matchesIndex(file))
        for (field in listOf(16, 20, 24)) {
            // A mismatch in the stored CRC, compressed size or decoded size also blocks replacement.
            file.writeBytes(bytes.clone().apply { this[second + field]++ })
            assertFalse(matchesIndex(file))
        }
    }

    private fun matchesIndex(file: File): Boolean = RemoteZipReader(LocalRandomAccessSource(file)).use { reader ->
        val names = reader.useEntries { entries -> entries.filter { it.isFile }.map { it.name }.toList() }
        matchesZipIndex(file.inputStream(), names, reader) {}
    }
}
