package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Bitmap
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OriginalScanTest {
    private fun header(components: Int = 1, marker: Int = 0xffc0, extra: Int? = null) = Buffer().apply {
        writeShort(0xffd8)
        writeShort(0xffe0).writeShort(16).writeUtf8("JFIF").write(ByteArray(10))
        if (extra != null) writeShort(extra).writeShort(3).writeByte(0)
        writeShort(marker).writeShort(11).writeByte(8).writeShort(4096).writeShort(3072)
        writeByte(components).writeByte(1).writeByte(0x11).writeByte(0)
        writeShort(0xffda).writeShort(8).writeByte(1).write(ByteArray(5))
        writeShort(0xffd9)
    }

    @Test
    fun onlySimpleSingleComponentJfifCanTakeThePlatformPath() {
        val source = header()
        val bytes = source.snapshot()
        assertEquals(OriginalScan(3072, 4096), originalScanHeader(source))
        assertEquals(bytes, source.snapshot())
        assertNull(originalScanHeader(header(components = 3)))
        assertNull(originalScanHeader(header(components = 4)))
        assertNull(originalScanHeader(header(marker = 0xffc2)))
        for (marker in listOf(0xffe1, 0xffe2, 0xffee)) {
            assertNull(originalScanHeader(header(extra = marker)))
        }
        for (size in 0 until bytes.size) {
            assertNull(originalScanHeader(Buffer().write(bytes.substring(0, size))))
        }
        val invalid = Buffer().writeShort(0xffd8).writeInt(0xffe0ffff.toInt()).write(ByteArray(32)).writeShort(0xffd9)
        assertNull(originalScanHeader(invalid))
    }

    @Test
    fun viewportTextureAndMemoryBoundsProtectAlreadySampledAndOversizeImages() {
        val scan = OriginalScan(3072, 4096)
        assertTrue(scan.fits(1440, 1920, 320f, 4096))
        assertTrue(OriginalScan(2496, 3328).fits(1440, 1920, 320f, 4096))
        assertFalse(scan.fits(1080, 1440, 320f, 4096))
        assertFalse(scan.fits(1440, 1920, 400f, 4096))
        assertFalse(scan.fits(1440, 1920, 320f, 2048))
        assertFalse(scan.fits(0, 0, 320f, 4096))
        assertFalse(scan.fits(1440, 1920, Float.NaN, 4096))
        val excluded = listOf(
            OriginalScan(3073, 4096), OriginalScan(3199, 4692), OriginalScan(1900, 3328),
            OriginalScan(4992, 3328), OriginalScan(Int.MAX_VALUE, Int.MAX_VALUE),
        )
        for (blocked in excluded) {
            assertFalse(blocked.fits(1440, 1920, 320f, 8192))
        }
    }

    @Test
    fun replacingOneTileDoesNotGrantExtraNeighbours() {
        val mib = 1024L * 1024
        val free = 1_115_656_192L
        val threshold = 226_492_416L
        assertTrue(allowOriginalScan(3900 * mib, free, threshold, false))
        assertFalse(allowExtraScanNeighbours(3900 * mib, free, threshold, false))
        assertFalse(allowOriginalScan(3900 * mib, free, threshold, true))
        assertFalse(allowOriginalScan(3000 * mib, free, threshold, false))
        assertFalse(allowOriginalScan(3900 * mib, threshold + 768 * mib - 1, threshold, false))
        assertTrue(allowOriginalScan(3584 * mib, threshold + 768 * mib, threshold, false))
    }

    @Test
    fun onlyTheAcceptedBitmapTransfersToTheHolder() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val accepted = mockk<Bitmap>(relaxed = true)
        val stale = mockk<Bitmap>(relaxed = true)
        assertTrue(offerOriginalScan(io, { accepted }) { it === accepted })
        assertFalse(offerOriginalScan(io, { stale }) { false })
        assertFalse(offerOriginalScan(io, { null }) { error("No bitmap") })
        verify(exactly = 0) { accepted.recycle() }
        verify(exactly = 1) { stale.recycle() }
    }

    @Test
    fun cancellationDuringDecodeReleasesTheResultEvenWhenDispatchToMainIsCancelled() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val bitmap = mockk<Bitmap>(relaxed = true)
        val task = launch {
            val owner = coroutineContext.job
            offerOriginalScan(io, {
                owner.cancel()
                bitmap
            }) { error("Cancelled holder") }
        }
        task.join()
        assertTrue(task.isCancelled)
        verify(exactly = 1) { bitmap.recycle() }
    }
}
