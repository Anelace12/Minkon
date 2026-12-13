package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import androidx.recyclerview.widget.isWebtoonReadingItem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebtoonLayoutManagerTest {
    private fun selected(vararg items: Pair<Int, Int>): Int =
        items.indexOfLast { (top, bottom) -> isWebtoonReadingItem(0, 640, top, bottom) }

    @Test
    fun jumpingToTheTopOfATallStripSkipsThePreviousPrefetchedPage() {
        assertEquals(1, selected(-860 to 0, 0 to 860, 860 to 1720))
        assertEquals(0, selected(0 to 860))
        assertEquals(0, selected(-20 to 840))
    }

    @Test
    fun aPeekDoesNotAdvanceUntilTheNextPageEndsOrCoversTheScreen() {
        assertEquals(0, selected(-23 to 617, 617 to 1257))
        assertEquals(0, selected(-639 to 1, 1 to 641))
        assertEquals(1, selected(-640 to 0, 0 to 640))
        assertEquals(2, selected(-200 to 12, 12 to 340, 340 to 640, 640 to 800))
    }

    @Test
    fun touchingEitherEdgeAndEmptyBoundsDoNotCountAsVisible() {
        assertEquals(-1, selected(-900 to -400, -400 to 0, 640 to 860, 860 to 900))
        assertFalse(isWebtoonReadingItem(8, 648, -180, 8))
        assertFalse(isWebtoonReadingItem(8, 648, 648, 800))
        assertFalse(isWebtoonReadingItem(8, 648, 500, 500))
        assertFalse(isWebtoonReadingItem(8, 8, 0, 800))
        assertTrue(isWebtoonReadingItem(8, 648, 8, 800))
    }
}
