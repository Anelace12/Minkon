package eu.kanade.tachiyomi

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SmallImageCacheTest {
    @Test
    fun onlyKeepASmallCacheWithEnoughHeadroomOverTheLowMemoryThreshold() {
        val mib = 1024L * 1024L
        val threshold = 300 * mib
        val available = threshold + 768 * mib
        assertTrue(keepSmallImageCache(12 * mib, available, threshold, false))
        assertFalse(keepSmallImageCache(12 * mib + 1, available, threshold, false))
        assertFalse(keepSmallImageCache(mib, available - 1, threshold, false))
        assertFalse(keepSmallImageCache(mib, threshold - 1, threshold, false))
        assertFalse(keepSmallImageCache(mib, available, threshold, true))
    }
}
