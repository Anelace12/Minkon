package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShelfPageTest {
    @Test
    fun shortLandscapeKeepsThePressedBookVisibleWhenSelectionChangesTheViewport() {
        for (anchor in 0 until 28) {
            val before = ShelfPage.fit(590f, 92f, 6, false, true, 1.3f, 28, anchor)
            val selecting = ShelfPage.fit(590f, 151f, 6, false, true, 1.3f, 28, anchor)
            assertEquals(2, before.columns)
            assertEquals(6, selecting.columns)
            assertTrue(anchor in before.start until before.end)
            assertTrue(anchor in selecting.start until selecting.end)
        }
        assertEquals(1, ShelfPage.fit(590f, 92f, 0, true, false, 1.3f, 28, 0).columns)
        assertEquals(1, ShelfPage.fit(590f, 92f, 1, false, false, 1.3f, 28, 0).columns)
    }

    @Test
    fun paginationVisitsEverySeriesEvenOnPartialFinalScreen() {
        for (count in 1..100) {
            val visited = mutableListOf<Int>()
            var anchor = 0
            while (true) {
                val p = ShelfPage(3, 2, count, anchor)
                visited += p.start until p.end
                val next = p.startAfter(1)
                if (next == p.start) break
                anchor = next
            }
            assertEquals((0 until count).toList(), visited)
        }
    }

    @Test
    fun rotationReflowsAroundAnchorAndDeletedSeriesClampToLastPage() {
        for (width in listOf(180f, 480f, 800f)) {
            val p = ShelfPage.fit(width, 486f, 0, false, true, 1f, 63, 43)
            assertTrue(43 in p.start until p.end)
        }
        val last = ShelfPage(3, 2, 11, 100)
        assertEquals(6, last.start)
        assertEquals(0, last.startAfter(-1))
    }

    @Test
    fun tinyViewportAndEmptyListHaveSafeBounds() {
        val p = ShelfPage.fit(320f, 8f, 0, true, false, 2f, 0, 3)
        assertEquals(1, p.rows)
        assertEquals(1, p.columns)
        assertEquals(0, p.pages)
        assertEquals(0, p.startAfter(1))
    }
}
