package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PagerSplitTest {
    private fun chapter(volume: Long, count: Int): ReaderChapter {
        val chapter = ReaderChapter(ChapterImpl().apply {
            id = volume
            url = "volume/$volume"
            name = "Book $volume"
            chapter_number = volume.toFloat()
        })
        chapter.state = ReaderChapter.State.Loaded(List(count) { ReaderPage(it).apply { this.chapter = chapter } })
        return chapter
    }

    private val prev = chapter(1, 5)
    private val current = chapter(2, 2)
    private val next = chapter(3, 3)
    private val window = ViewerChapters(current, prev, next)
    private val ReaderChapter.first get() = pages!!.first()
    private val ReaderChapter.last get() = pages!!.last()

    @Test
    fun decodeAheadFollowsPhysicalOrderAndStopsAtChapterBoundaries() {
        val middle = prev.pages!![2]
        assertEquals(prev.last, middle.decodeAhead(true))
        assertEquals(prev.first, middle.decodeAhead(false))
        assertEquals(null, prev.last.decodeAhead(true))
        assertEquals(null, current.first.decodeAhead(false))
        assertEquals(null, InsertPage(middle).decodeAhead(true))
        assertEquals(null, ReaderPage(2).apply { chapter = prev }.decodeAhead(false))
    }

    private fun withAdapter(rtl: Boolean = false, block: PagerViewerAdapter.(PagerViewer) -> Unit) {
        mockkStatic("eu.kanade.tachiyomi.util.system.ContextExtensionsKt") {
            val viewer: PagerViewer = if (rtl) {
                mockk<R2LPagerViewer>(relaxed = true)
            } else {
                mockk<L2RPagerViewer>(relaxed = true)
            }
            every { viewer.activity.createReaderThemeContext() } returns mockk()
            every { viewer.config.dualPageSplitActive } returns true
            val adapter = spyk(PagerViewerAdapter(viewer))
            every { adapter.notifyDataSetChanged() } returns Unit
            adapter.setChapters(window, false)
            adapter.block(viewer)
        }
    }

    private fun PagerViewerAdapter.halves() = joinedItems.mapNotNull { it.first as? InsertPage }

    @Test
    fun preloadKeepsLiveTurnPagesButRejectsNeighborsAndReplacementEditions() {
        val half = InsertPage(current.first)
        assertEquals(true, current.ownsTurnPage(current.last))
        assertEquals(true, current.ownsTurnPage(half))
        assertEquals(false, current.ownsTurnPage(next.first))
        assertEquals(false, chapter(2, 2).ownsTurnPage(current.first))
        current.state = ReaderChapter.State.Loaded(listOf(ReaderPage(0).apply { chapter = current }))
        assertEquals(false, current.ownsTurnPage(half))
    }

    @Test
    fun longNeighborNeverInsertsItsLastHalfIntoShortCurrentBook() = withAdapter {
        onPageSplit(prev.last, InsertPage(prev.last))
        setChapters(window, false)
        assertEquals(emptyList<InsertPage>(), halves())
    }

    @Test
    fun sameIndexInTwoNeighborsKeepsOnlyTheSelectedParent() = withAdapter(rtl = true) {
        val expected = InsertPage(prev.first)
        onPageSplit(prev.first, expected)
        onPageSplit(next.first, InsertPage(next.first))
        setChapters(window, false)
        assertEquals(emptyList<InsertPage>(), halves())
        setChapters(ViewerChapters(prev, null, current), false)
        assertEquals(listOf(expected), halves())
        assertEquals(prev.first, joinedItems[joinedItems.indexOfFirst { it.first === expected } + 1].first)
    }

    @Test
    fun repeatedSplitAndRebuildRetainTheCurrentHalfOnce() = withAdapter {
        onPageSplit(current.first, InsertPage(current.first))
        onPageSplit(current.first, InsertPage(current.first))
        setChapters(window, false)
        assertEquals(listOf(current.first), halves().map { it.parent })
        cleanupPageSplit()
        setChapters(window, false)
        assertEquals(emptyList<InsertPage>(), halves())
    }

    @Test
    fun aReplacementWithTheSameBookIdCannotInheritItsPredecessorsImage() = withAdapter {
        val old = next.first
        onPageSplit(old, InsertPage(old))
        val replacement = chapter(3, 1)
        setChapters(ViewerChapters(replacement, current, null), false)
        onPageSplit(old, InsertPage(old))
        assertEquals(emptyList<InsertPage>(), halves())
    }

    @Test
    fun disablingSplitsDiscardsPendingNeighborsAndLateCallbacks() = withAdapter { viewer ->
        onPageSplit(next.first, InsertPage(next.first))
        every { viewer.config.dualPageSplitActive } returns false
        cleanupPageSplit()
        onPageSplit(current.first, InsertPage(current.first))
        setChapters(ViewerChapters(next, current, null), false)
        assertEquals(emptyList<InsertPage>(), halves())
    }

    @Test
    fun backwardEntryUsesLastHalfButRefreshingTheBookDoesNotJump() = withAdapter { viewer ->
        val half = InsertPage(prev.last)
        onPageSplit(prev.last, half)
        every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === prev.last }
        val previousWindow = ViewerChapters(prev, null, current)
        setChapters(previousWindow, false)
        every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === prev.first }
        setChapters(previousWindow, false)
        verify(exactly = 1) { viewer.moveToPage(half) }
    }

    @Test
    fun disablingSplitOnSecondHalfStaysOnThatPhysicalPage() = withAdapter { viewer ->
        val half = InsertPage(current.first)
        onPageSplit(current.first, half)
        val target = joinedItems.indexOfFirst { it.first === current.first }
        every { viewer.pager.currentItem } returns target + 1
        cleanupPageSplit()
        verify { viewer.pager.setCurrentItem(target, false) }
        assertEquals(current.first, joinedItems[target].first)
    }

    @Test
    fun clearingTheWindowDropsDistantNeighbors() = withAdapter {
        onPageSplit(prev.first, InsertPage(prev.first))
        setChapters(ViewerChapters(next, current, null), false)
        setChapters(ViewerChapters(prev, null, current), false)
        assertEquals(emptyList<InsertPage>(), halves())
    }
}
