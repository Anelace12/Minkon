package eu.kanade.tachiyomi.data.coil

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.ImageUtil.Side

class TachiyomiImageDecoderTest {
    @Test
    fun pngRegionsUseOriginalCoordinatesAndOmitOnlyAnOddGutter() {
        for (width in listOf(2, 3, 4992, 4993)) {
            val height = if (width < 4) 1 else 3328
            val left = PngHalf(width, height, Side.LEFT, cropBorders = false)
            val right = PngHalf(width, height, Side.RIGHT, cropBorders = false)
            assertEquals(0 until (width / 2), left.columns)
            assertEquals((width - width / 2) until width, right.columns)
            assertEquals(width % 2, right.columns.first - left.columns.last - 1)
            for (half in listOf(left, right)) {
                assertEquals(width / 2, half.width)
                assertEquals(height, half.height)
                assertTrue(half.accepts(width / 2, height, 1))
                assertFalse(half.accepts(width, height, 1))
            }
        }
    }

    @Test
    fun rejectsCroppedOrNonWidePngInsteadOfReturningAFullImage() {
        assertThrows(IllegalArgumentException::class.java) { PngHalf(4992, 3328, Side.LEFT, cropBorders = true) }
        for ((width, height) in listOf(0 to 0, 2 to -1, 2 to 0, 2 to 2, 2 to 3)) {
            assertThrows(IllegalArgumentException::class.java) { PngHalf(width, height, Side.RIGHT, false) }
        }
    }

    @Test
    fun sampledRegionMayRoundByOnePixelButCannotBeAnEntireSampledSpread() {
        val half = PngHalf(4995, 3329, Side.RIGHT, false)
        assertEquals(2498..4994, half.columns)
        assertTrue(half.accepts(1248, 1664, 2))
        assertTrue(half.accepts(1249, 1665, 2))
        assertTrue(half.accepts(625, 832, 4))
        assertFalse(half.accepts(2497, 1664, 2))
        assertFalse(half.accepts(2497, 3329, 2))
        assertFalse(half.accepts(1248, 1663, 2))
        assertFalse(half.accepts(0, 0, 1))
        assertFalse(half.accepts(2497, 3329, 0))
        assertTrue(PngHalf(3, 1, Side.LEFT, false).accepts(1, 1, 4))
    }
}
