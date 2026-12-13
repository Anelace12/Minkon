package eu.kanade.tachiyomi.ui.reader.viewer.pager

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SplitPageBitmapTest {
    private val mib = 1024L * 1024

    private fun fits(
        width: Int,
        height: Int,
        ram: Int = 3900,
        spare: Int = 1024,
        low: Boolean = false,
        limit: Int = 8192,
    ) = fitsSplitBitmap(width, height, limit, ram * mib, (spare + 256) * mib, 256 * mib, low)

    @Test
    fun originalSizeHalfMustFitTheDeviceTier() {
        for ((ram, width) in listOf(1800 to 1024, 2800 to 1536, 3900 to 2048, 7800 to 2048)) {
            assertTrue(fits(width, 4096, ram))
            assertFalse(fits(width + 1, 4096, ram))
        }
        assertTrue(fits(2052, 3000))
        assertFalse(fits(2052, 3000, ram = 1800))
        assertFalse(fits(3199, 4692))
    }

    @Test
    fun pressureAndUnknownCapacityPreferTheFallback() {
        assertTrue(fits(2048, 4096, spare = 256))
        assertFalse(fits(2048, 4096, spare = 255))
        assertFalse(fits(1024, 1024, spare = -1))
        assertFalse(fits(1024, 1024, low = true))
        assertFalse(fits(1024, 1024, ram = 0))
    }

    @Test
    fun extraNeighboursNeedEnoughPhysicalAndAvailableMemory() {
        fun canExpand(ram: Int, free: Int, low: Boolean = false) =
            allowExtraScanNeighbours(ram * mib, free * mib, 256 * mib, low)
        assertTrue(canExpand(3584, 1280))
        assertFalse(canExpand(3072, 1536))
        assertFalse(canExpand(4096, 1279))
        assertFalse(canExpand(4096, 2048, low = true))
        assertFalse(canExpand(4096, 200))
    }

    @Test
    fun noOversizeTextureOrIntegerOverflow() {
        assertFalse(fits(512, 8193))
        assertFalse(fits(4097, 512, limit = 4096))
        assertFalse(fits(0, 3000))
        assertFalse(fits(Int.MAX_VALUE, Int.MAX_VALUE, limit = Int.MAX_VALUE))
    }
}
