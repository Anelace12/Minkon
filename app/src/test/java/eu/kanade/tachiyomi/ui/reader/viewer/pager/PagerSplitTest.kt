package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Color
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope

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

    @Test
    fun largePortraitWindowStaysInsideOneEditionAndAvoidsKnownMixedSpreads() {
        val pages = chapter(4, 12).pages!!
        val center = pages[5]
        assertEquals(false, center.hasScanNeighbours(2496, 3327, true))
        assertEquals(true, center.hasScanNeighbours(2496, 3328, true))
        assertEquals(false, center.hasScanNeighbours(1080, 4095, true))
        assertEquals(true, center.hasScanNeighbours(1080, 4096, true))
        assertEquals(false, center.hasScanNeighbours(1999, 4000, true))
        assertEquals(true, center.hasScanNeighbours(2000, 4000, true))
        assertEquals(true, center.hasScanNeighbours(3072, 4096, true))
        assertEquals(false, pages[1].hasScanNeighbours(3072, 4096, false))
        assertEquals(false, pages[10].hasScanNeighbours(3072, 4096, false))
        val stale = ReaderPage(5).apply { chapter = center.chapter }
        assertEquals(false, stale.isInteriorSingleScan())
        assertEquals(false, pages[1].isInteriorSingleScan())
        assertEquals(false, pages[10].isInteriorSingleScan())
        assertEquals(false, stale.hasScanNeighbours(3072, 4096, false))
        InsertPage(pages[7])
        assertEquals(true, center.isInteriorSingleScan())
        assertEquals(false, center.hasScanNeighbours(2496, 3328, true))
        assertEquals(true, center.hasScanNeighbours(2496, 3328, false))
        assertEquals(true, pages[4].hasScanNeighbours(2496, 3328, true))
        val secondHalf = InsertPage(center)
        assertEquals(false, center.isInteriorSingleScan())
        assertEquals(false, secondHalf.isInteriorSingleScan())
        assertEquals(false, secondHalf.hasScanNeighbours(3072, 4096, true))
        assertEquals(false, center.hasScanNeighbours(3072, 4096, false))
    }

    @Test
    fun aLateSplitOnlyAffectsTheCurrentPhysicalWindow() {
        val book = chapter(4, 16)
        val pages = book.pages!!
        val selected = pages[7]
        assertEquals(true, selected.hasScanNeighbours(2496, 3328, splitting = true))
        assertEquals(false, selected.hasNearbySplit())
        InsertPage(chapter(5, 16).pages!![9])
        assertEquals(false, selected.hasNearbySplit())

        val half = InsertPage(pages[9])
        assertEquals(true, selected.hasNearbySplit())
        assertEquals(true, half.hasNearbySplit())
        assertEquals(true, pages[11].hasNearbySplit())
        assertEquals(false, pages[6].hasNearbySplit())
        assertEquals(false, pages[12].hasNearbySplit())
        assertEquals(false, selected.hasScanNeighbours(2496, 3328, splitting = true))
        assertEquals(true, selected.hasScanNeighbours(2496, 3328, splitting = false))

        // If the edition changes before the posted check, neither old slot is live.
        book.state = ReaderChapter.State.Loaded(List(16) { ReaderPage(it).apply { chapter = book } })
        InsertPage(book.pages!![9])
        assertEquals(false, selected.hasNearbySplit())
        assertEquals(false, half.hasNearbySplit())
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
    fun togglingOffThenOnInsideSettingsKeepsTheLiveSlotEvenDuringAChapterUpdate() = runTest {
        val split = MutableStateFlow(true)
        val memory = InMemoryPreferenceStore()
        val store = object : PreferenceStore by memory {
            override fun getBoolean(key: String, defaultValue: Boolean): Preference<Boolean> {
                val original = memory.getBoolean(key, defaultValue)
                if (key != "pref_dual_page_split") return original
                return object : Preference<Boolean> by original {
                    override fun get() = split.value
                    override fun changes() = split
                }
            }
        }
        val ui = UiPreferences(store)
        val inject = mockk<InjektScope> {
            every { getInstance<UiPreferences>(UiPreferences::class.java) } returns ui
        }
        mockkStatic("uy.kohesive.injekt.InjektKt", "android.graphics.Color") {
            every { Injekt } returns inject
            every { Color.argb(any<Int>(), any<Int>(), any<Int>(), any<Int>()) } returns 0
            withAdapter { viewer ->
                val config = PagerConfig(viewer, backgroundScope, ReaderPreferences(store))
                every { viewer.config } returns config
                config.imagePropertyChangedListener = config::onImagePropertyChanged
                testScheduler.runCurrent()
                val initial = config.imageFingerprint()
                val half = InsertPage(current.first)
                onPageSplit(current.first, half)
                config.deferImagePropertyRefresh()
                split.value = false
                testScheduler.runCurrent()
                assertEquals(true, config.pendingImagePropertyChange)
                assertNotEquals(initial, config.imageFingerprint())
                setChapters(window, false)
                assertEquals(listOf(half), halves())
                split.value = true
                testScheduler.runCurrent()
                config.flushImagePropertyRefresh()
                assertEquals(initial, config.imageFingerprint())
                assertEquals(listOf(half), halves())

                config.deferImagePropertyRefresh()
                split.value = false
                testScheduler.runCurrent()
                config.bindRefreshAdapter {
                    config.applySplitPreferences()
                    refresh()
                }
                config.flushImagePropertyRefresh()
                assertEquals(false, config.dualPageSplitActive)
                assertEquals(emptyList<InsertPage>(), halves())
            }
        }
    }

    @Test
    fun splitReadAheadTracksBothHalvesAndReadingDirectionsWithoutInsertingAnything() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val book = chapter(4, 5)
            setChapters(ViewerChapters(book, prev, next), false)
            val pages = book.pages!!
            val inserts = pages.map { InsertPage(it) }
            pages.indices.forEach { onPageSplit(pages[it], inserts[it]) }
            val slots = joinedItems.toList()
            for (series in listOf(pages, inserts)) {
                for (index in series.indices) {
                    val selected = series[index]
                    every { viewer.pager.currentItem } returns slots.indexOfFirst { it.first === selected }
                    assertEquals(series.getOrNull(index + 1), secondSplitNeighbour(selected, true))
                    assertEquals(series.getOrNull(index - 1), secondSplitNeighbour(selected, false))
                }
            }
            assertEquals(slots, joinedItems)
        }
    }

    @Test
    fun aLateInsertChangesTheSecondSlotButCannotPrewarmAStaleOrDistantImage() = withAdapter { viewer ->
        val first = current.first
        val last = current.last
        val firstInsert = InsertPage(first)
        assertEquals(true, canSplit(first))
        onPageSplit(first, firstInsert)
        assertEquals(false, canSplit(first))
        every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === first }
        assertEquals(last, secondSplitNeighbour(first, true))
        assertEquals(false, last.hasSplitPage)
        every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === firstInsert }
        assertEquals(null, secondSplitNeighbour(first, true))
        assertEquals(null, secondSplitNeighbour(firstInsert, true))
        val lastInsert = InsertPage(last)
        onPageSplit(last, lastInsert)
        assertEquals(lastInsert, secondSplitNeighbour(firstInsert, true))
        every { viewer.config.dualPageSplitActive } returns false
        assertEquals(null, secondSplitNeighbour(firstInsert, true))
        every { viewer.config.dualPageSplitActive } returns true
        current.state = ReaderChapter.State.Loaded(List(2) { ReaderPage(it).apply { chapter = current } })
        assertEquals(null, secondSplitNeighbour(firstInsert, true))
        assertEquals(false, canSplit(current.first))
    }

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
