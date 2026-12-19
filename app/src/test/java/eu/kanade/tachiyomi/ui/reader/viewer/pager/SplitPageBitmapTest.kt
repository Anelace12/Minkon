package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.content.ComponentCallbacks2
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun onlyScreenSizedQuantizedHalvesGetTheSmallerBudget() {
        val budget = SplitNeighbourBudget()
        fun choose(ram: Int, spare: Int, quantized: Boolean = true, pixels: Long = 720L * 1280, low: Boolean = false) =
            budget.choose(ram * mib, (spare + 256) * mib, 256 * mib, low, quantized, pixels)
        assertEquals(SplitHistory.OFF, choose(1200, 768))
        assertEquals(SplitHistory.OFF, choose(1490, 768, quantized = false))
        assertEquals(SplitHistory.OFF, choose(3000, 768, pixels = mib + 1))
        assertEquals(SplitHistory.OFF, choose(1490, 768, pixels = 0))
        assertEquals(SplitHistory.SMALL, choose(1490, 512, pixels = mib))
        assertEquals(SplitHistory.OFF, choose(1490, 511))
        assertEquals(SplitHistory.OFF, choose(1490, 639))
        assertEquals(SplitHistory.SMALL, choose(1490, 640))
        assertEquals(SplitHistory.OFF, choose(1490, 768, low = true))
        assertEquals(SplitHistory.OFF, choose(1490, 512))
        assertEquals(SplitHistory.SMALL, choose(1490, 700))
        budget.onPressure()
        assertEquals(SplitHistory.OFF, choose(1490, 600))
        // Never bypass the higher threshold or the recovery margin on a larger device.
        assertEquals(SplitHistory.OFF, choose(3900, 900))
        assertEquals(SplitHistory.OFF, choose(3900, 1024))
        assertEquals(SplitHistory.FULL, choose(3900, 1152, quantized = false))
    }

    @Test
    fun aSmallRecoveryAfterTrimmingDoesNotReallocateTheDroppedTiles() {
        val budget = ScanNeighbourBudget()
        fun expand(spare: Int, low: Boolean = false) =
            budget.canExpand(3900 * mib, (spare + 256) * mib, 256 * mib, low)
        assertTrue(expand(1024))
        assertFalse(expand(1023))
        assertFalse(expand(1024))
        assertFalse(expand(1151))
        assertTrue(expand(1152))
        assertTrue(expand(1024))
        budget.onPressure()
        assertFalse(expand(1100))
        assertTrue(expand(1280))
        assertFalse(expand(1280, low = true))
        assertFalse(expand(1100))
    }

    @Test
    @Suppress("DEPRECATION")
    fun shortBackgroundKeepsReadyScansButPressureReleasesOuterHolders() {
        assertFalse(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertTrue(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
        assertTrue(shouldTrimExtraScanNeighbours(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun noOversizeTextureOrIntegerOverflow() {
        assertFalse(fits(512, 8193))
        assertFalse(fits(4097, 512, limit = 4096))
        assertFalse(fits(0, 3000))
        assertFalse(fits(Int.MAX_VALUE, Int.MAX_VALUE, limit = Int.MAX_VALUE))
    }
}
