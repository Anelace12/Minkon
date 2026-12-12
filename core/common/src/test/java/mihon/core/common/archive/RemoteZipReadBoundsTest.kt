package mihon.core.common.archive

import mihon.core.common.archive.RemoteZipReader.RemoteZipUnsupportedException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RemoteZipReadBoundsTest {
    private val name = "1.jpg"
    private val page = byteArrayOf(1, 2, 3, 4)

    private fun archive(): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(page)
            zip.closeEntry()
        }
    }.toByteArray()

    private class Source(val data: ByteArray, val block: Int = Int.MAX_VALUE) : RandomAccessSource {
        var probes = 0
        val reads = mutableListOf<Pair<Long, Int>>()
        var failure: Exception? = null

        override val size: Long get() {
            probes++
            return data.size.toLong()
        }

        override fun read(offset: Long, length: Int): ByteArray {
            failure?.let { throw it }
            reads.add(offset to length)
            val start = offset.toInt()
            return data.copyOfRange(start, start + minOf(block, length))
        }

        override fun close() = Unit
    }

    @Test
    fun chunkedSourceCanReadThroughEndOfFileWithoutExtraSizeProbes() {
        val source = Source(archive(), block = 3)
        RemoteZipReader(source).use { reader ->
            assertArrayEquals(page.copyOf(2), reader.peek(name, 2))
            assertArrayEquals(page, requireNotNull(reader.getInputStream(name)).use { it.readBytes() })
        }
        assertEquals(1, source.probes)
    }

    @Test
    fun missingEndRecordIsRejectedEvenWhenPartOfTheSignatureRemains() {
        val bytes = archive()
        for (length in listOf(0, 5, bytes.size - 1)) {
            val source = Source(bytes.copyOf(length))
            assertThrows(RemoteZipUnsupportedException::class.java) { RemoteZipReader(source) }
            assertEquals(if (length < 22) 0 else 1, source.reads.size)
        }
    }

    @Test
    fun truncatedDirectoryFailsBeforeRequestingAnImpossibleRange() {
        val bytes = archive()
        val end = bytes.size - 22
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putInt(end + 12, bytes.size)
        val source = Source(bytes)
        assertThrows(RemoteZipUnsupportedException::class.java) { RemoteZipReader(source) }
        assertEquals(listOf(0L to bytes.size), source.reads)
    }

    @Test
    fun entryPastEndOfFileDoesNotReadItsPayload() {
        val bytes = archive()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val directory = buffer.getInt(bytes.size - 22 + 16)
        buffer.putInt(directory + 20, bytes.size)
        val source = Source(bytes)
        RemoteZipReader(source).use { reader ->
            source.reads.clear()
            assertThrows(RemoteZipUnsupportedException::class.java) { reader.getInputStream(name) }
            assertEquals(listOf(0L to 30), source.reads)
        }
    }

    @Test
    fun zip64OffsetsCannotWrapAroundOrTriggerAnOutOfRangeRead() {
        val bytes = archive()
        val end = bytes.size - 22
        // Insert a ZIP64 locator before the ordinary end record. The 56-byte record
        // cannot fit at either offset, even if addition would wrap to a negative value.
        for (offset in listOf(-1L, Long.MAX_VALUE - 4)) {
            val data = ByteBuffer.allocate(bytes.size + 20).order(ByteOrder.LITTLE_ENDIAN)
                .put(bytes, 0, end)
                .putInt(0x07064b50).putInt(0).putLong(offset).putInt(1)
                .put(bytes, end, 22)
                .putInt(end + 20 + 12, -1)
                .array()
            val source = Source(data)
            assertThrows(RemoteZipUnsupportedException::class.java) { RemoteZipReader(source) }
            assertEquals(listOf(0L to data.size), source.reads)
        }
    }

    @Test
    fun transportFailuresAndCancellationRemainDistinguishableFromFormatFailures() {
        val source = Source(archive())
        RemoteZipReader(source).use { reader ->
            for (failure in listOf(IOException(), CancellationException())) {
                source.failure = failure
                assertSame(failure, assertThrows(Exception::class.java) { reader.getInputStream(name) })
            }
        }
    }
}
