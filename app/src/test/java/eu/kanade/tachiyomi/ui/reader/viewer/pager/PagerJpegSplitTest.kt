package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.tachiyomi.data.coil.splitColumns
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.ImageUtil.Side

class PagerJpegSplitTest {
    @Test
    fun bothReadingDirectionsAndInversionUseOppositeHalves() {
        for (ltr in listOf(false, true)) {
            for (inverted in listOf(false, true)) {
                val leftFirst = if (inverted) !ltr else ltr
                assertEquals(if (leftFirst) Side.LEFT else Side.RIGHT, splitSideFor(ltr, false, inverted))
                assertEquals(if (leftFirst) Side.RIGHT else Side.LEFT, splitSideFor(ltr, true, inverted))
            }
        }
    }

    @Test
    fun nativeRegionsMatchTheExistingSplitIncludingOddCenterColumns() {
        assertEquals(0..2495, splitColumns(4992, Side.LEFT))
        assertEquals(2496..4991, splitColumns(4992, Side.RIGHT))
        assertEquals(0..2495, splitColumns(4993, Side.LEFT))
        assertEquals(2497..4992, splitColumns(4993, Side.RIGHT))
        assertEquals(1..1, splitColumns(2, Side.RIGHT))
    }
}
