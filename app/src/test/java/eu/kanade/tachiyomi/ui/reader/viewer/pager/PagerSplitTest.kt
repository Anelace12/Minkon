package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Color
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.ImageUtil.Side
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope

class PagerSplitTest {
    @Test
    fun `page margins stay opaque in standard and monochrome reading`() = runTest {
        val store = InMemoryPreferenceStore()
        val ui = UiPreferences(store)
        val inject = mockk<InjektScope> {
            every { getInstance<UiPreferences>(UiPreferences::class.java) } returns ui
        }
        mockkStatic("uy.kohesive.injekt.InjektKt", "android.graphics.Color") {
            every { Injekt } returns inject
            every { Color.argb(any<Int>(), any<Int>(), any<Int>(), any<Int>()) } returns 0
            withAdapter { viewer ->
                val config = PagerConfig(viewer, backgroundScope, ReaderPreferences(store))
                fun checkColor(theme: Int, expected: Int) {
                    config.themeToColor(theme)
                    assertEquals(expected, config.pageCanvasColor)
                }
                checkColor(ReaderPreferences.ReaderTheme.WHITE, Color.WHITE)
                checkColor(ReaderPreferences.ReaderTheme.BLACK, Color.BLACK)
                checkColor(ReaderPreferences.ReaderTheme.GRAY, 0xFF202125.toInt())
                ui.einkMode.set(true)
                checkColor(ReaderPreferences.ReaderTheme.GRAY, Color.GRAY)
                ui.einkColorDisplay.set(true)
                checkColor(ReaderPreferences.ReaderTheme.GRAY, 0xFF202125.toInt())
            }
        }
    }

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
    fun pageProgressIsUncoveredForRetriesUnlessAHeldFrameStillShowsStatus() {
        val viewer = mockk<L2RPagerViewer>(relaxed = true)
        var opening = true
        var held = false
        every { viewer.activity.isOpeningKomgaReader } answers { opening }
        every { viewer.isHoldingPage } answers { held }
        assertEquals(true, viewer.pageProgressCovered)
        opening = false
        assertEquals(false, viewer.pageProgressCovered)
        opening = true
        held = true
        assertEquals(true, viewer.pageProgressCovered)
        opening = false
        assertEquals(true, viewer.pageProgressCovered)
        held = false
        assertEquals(false, viewer.pageProgressCovered)
    }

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
    fun onlyAnUnsplitAdjacentPredecessorCanRedirectAnActualBackTurn() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val book = chapter(12, 4)
            setChapters(ViewerChapters(book, prev, next), false)
            val (first, second, third) = book.pages!!
            assertEquals(second, unresolvedPrevious(third, second))
            assertEquals(null, unresolvedPrevious(first, second))
            assertEquals(null, unresolvedPrevious(third, first))
            assertEquals(null, unresolvedPrevious(third, next.pages!![1]))
            assertEquals(null, unresolvedPrevious(third, chapter(12, 4).pages!![1]))
            assertEquals(null, unresolvedPrevious(InsertPage(third), second))
            every { viewer.config.dualPageRotateToFit } returns true
            assertEquals(null, unresolvedPrevious(third, second))
            every { viewer.config.dualPageRotateToFit } returns false
            val half = InsertPage(second)
            onPageSplit(second, half)
            assertEquals(null, unresolvedPrevious(third, second))
            assertEquals(null, unresolvedPrevious(third, half))
        }
    }

    @Test
    fun twoBackTurnsBeforeEitherFileArrivesStillSelectTheLastHalfOfTheTarget() {
        for (rtl in listOf(false, true)) withAdapter(rtl) {
            val book = chapter(12, 15)
            setChapters(ViewerChapters(book, prev, next), false)
            val pages = book.pages!!
            val cache = PagerPreparedCache(splitSide = { splitSideFor(!rtl, it is InsertPage, false) })
            val ten = cache.key(pages[9], null)
            val nine = unresolvedPrevious(pages[9], pages[8])
            val eight = unresolvedPrevious(pages[8], pages[7])
            assertEquals(cache.key(pages[8], null), cache.backTurnTarget(nine, false, ten))
            assertEquals(cache.key(pages[7], null), cache.backTurnTarget(eight, true, ten))
            // From a held 10, forward to 11 and 12, then back to 11 or 10.
            // The late image at 11 still needs its first half on retry.
            assertEquals(null, cache.backTurnTarget(unresolvedPrevious(pages[11], pages[10]), true, ten))
            assertEquals(null, cache.backTurnTarget(unresolvedPrevious(pages[10], pages[9]), true, ten))
            assertEquals(null, cache.backTurnTarget(unresolvedPrevious(pages[8], pages[9]), true, ten))
            assertEquals(null, cache.backTurnTarget(eight, true, null))
        }
    }

    @Test
    fun delayedReverseNeverReusesADifferentChapterEditionOrLayout() {
        val cache = PagerPreparedCache()
        val book = chapter(5, 10)
        val other = chapter(5, 10)
        val anchor = cache.key(book.last, null)
        val eight = book.pages!![7]
        assertEquals(null, cache.backTurnTarget(other.pages!![7], true, anchor))
        book.last.resetForReplacement()
        assertEquals(null, cache.backTurnTarget(eight, true, anchor))
        val replacement = cache.key(book.last, null)
        cache.beginLayoutChange()
        assertEquals(null, cache.backTurnTarget(eight, true, replacement))
        cache.finishLayoutChange()
        assertEquals(null, cache.backTurnTarget(eight, true, replacement))
        assertEquals(cache.key(eight, null), cache.backTurnTarget(eight, true, cache.key(book.last, null)))
    }

    @Test
    fun changingToDoublePagesMapsAnInsertBackToItsParentInEitherReadingDirection() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val book = chapter(12, 12)
            val chapters = ViewerChapters(book, null, null)
            setChapters(chapters, false)
            val pages = book.pages!!
            pages.forEach { onPageSplit(it, InsertPage(it)) }
            val parent = pages[3]
            val selected = halves().single { it.parent === parent }
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === selected }
            every { viewer.config.dualPageSplitActive } returns false
            every { viewer.config.doublePages } returns true
            setChapters(chapters, false)
            val target = joinedItems.indexOfFirst { it.first === parent || it.second === parent }
            assertNotEquals(-1, target)
            assertEquals(parent to null, joinedItems[target])
            assertEquals(emptyList<InsertPage>(), halves())
            verify { viewer.pager.setCurrentItem(target, false) }
            every { viewer.config.dualPageSplitActive } returns true
            every { viewer.config.doublePages } returns false
            assertEquals(true, returningToSplit)
            setChapters(chapters, false)
            assertEquals(false, returningToSplit)
        }
    }

    @Test
    fun outOfOrderNeighbourBoundsCannotAdvanceTheRequestedSpread() {
        for (rtl in listOf(false, true)) {
            for (request in listOf(6, 7)) withAdapter(rtl) { viewer ->
                val book = chapter(13, 12)
                val pages = book.pages!!
                book.requestedPage = request
                every { viewer.config.dualPageSplitActive } returns false
                every { viewer.config.doublePages } returns true
                setChapters(ViewerChapters(book, null, null), false)
                requestPage(pages[book.requestedPage])
                val item = joinedItems.indexOfFirst { it.first === pages[6] && it.second === pages[7] }
                assertNotEquals(-1, item)
                every { viewer.pager.currentItem } returns item
                // Bounds for the previous pair and the visible pair become
                // available together, but the previous holder fires first.
                pages[4].fullPage = true
                pages[6].fullPage = true
                splitDoublePages()
                val target = joinedItems.indexOfFirst { it.first === pages[request] }
                assertNotEquals(-1, target)
                verify { viewer.pager.setCurrentItem(target, false) }
            }
        }
    }

    @Test
    fun jumpingToAnUnrecognisedWidePartnerIgnoresTheFirstPagePreview() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val book = chapter(13, 12)
            val pages = book.pages!!
            val chapters = ViewerChapters(book, null, null)
            every { viewer.config.dualPageSplitActive } returns false
            every { viewer.config.doublePages } returns true
            setChapters(chapters, false)
            val item = joinedItems.indexOfFirst { it.first === pages[6] && it.second === pages[7] }
            every { viewer.pager.currentItem } returns item
            requestPage(pages[7])
            onSelectionChanged(item)
            assertEquals(0, book.requestedPage)
            assertEquals(true, waitingForRequestedSecond(pages[7], null))
            assertEquals(false, waitingForRequestedSecond(pages[7], pages[7]))
            assertEquals(false, waitingForRequestedSecond(pages[9], null))
            // A directory refresh can rebuild the provisional pair before its bounds arrive.
            setChapters(chapters, false)
            assertEquals(true, waitingForRequestedSecond(pages[7], null))
            pages[7].fullPage = true
            splitDoublePages()
            val target = joinedItems.indexOfFirst { it.first === pages[7] }
            assertNotEquals(-1, target)
            verify { viewer.pager.setCurrentItem(target, false) }
            assertEquals(0, book.requestedPage)
        }
    }

    @Test
    fun cachedWideLayoutCanRebuildUntilEitherPhysicalPageIsReplaced() {
        val (first, partner) = current.pages!!
        fun key() = PagerPreparedCache.PageKey(first.renderIdentity, partner.renderIdentity, first.index)
        val original = key()
        assertEquals(false, original.needsSpreadRebuild(first, partner))
        partner.fullPage = true
        assertEquals(true, original.needsSpreadRebuild(first, partner))
        assertEquals(false, original.needsSpreadRebuild(first, null))
        partner.resetForReplacement()
        first.fullPage = true
        assertEquals(false, original.needsSpreadRebuild(first, partner))
        val replacement = key()
        assertEquals(true, replacement.needsSpreadRebuild(first, partner))
        first.resetForReplacement()
        partner.fullPage = true
        assertEquals(false, replacement.needsSpreadRebuild(first, partner))
    }

    @Test
    fun changingTheRequestTurningAwayOrReplacingTheImageDropsTheOldPartner() = withAdapter { viewer ->
        val book = chapter(13, 12)
        val pages = book.pages!!
        book.requestedPage = 7
        every { viewer.config.dualPageSplitActive } returns false
        every { viewer.config.doublePages } returns true
        setChapters(ViewerChapters(book, null, null), false)
        val item = joinedItems.indexOfFirst { it.first === pages[6] && it.second === pages[7] }
        every { viewer.pager.currentItem } returns item
        requestPage(pages[7])
        requestPage(pages[6])
        assertEquals(false, waitingForRequestedSecond(pages[7], null))
        requestPage(pages[7])
        onSelectionChanged(item - 1)
        onSelectionChanged(item)
        assertEquals(false, waitingForRequestedSecond(pages[7], null))
        requestPage(pages[7])
        pages[7].resetForReplacement()
        assertEquals(false, waitingForRequestedSecond(pages[7], null))
        requestPage(pages[7])
        setChapters(ViewerChapters(chapter(14, 12), book, null), false)
        assertEquals(false, waitingForRequestedSecond(pages[7], null))
    }

    @Test
    fun serverJumpToMissingPartnerSurvivesALateNeighbourRebuild() = withAdapter { viewer ->
        val book = chapter(13, 8)
        book.requestedPage = 2
        val pages = book.pages!!
        every { viewer.config.dualPageSplitActive } returns false
        every { viewer.config.doublePages } returns true
        setChapters(ViewerChapters(book, null, null), false)
        every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === pages[4] }
        every { viewer.activity.viewModel.waitingForServerSecond(pages[5], null) } returns true
        pages[4].fullPage = true
        splitDoublePages()
        val target = joinedItems.indexOfFirst { it.first === pages[5] }
        assertNotEquals(-1, target)
        verify { viewer.pager.setCurrentItem(target, false) }
    }

    @Test
    fun anEditionReplacementCannotInheritOldLayoutHints() {
        val page = current.first
        InsertPage(page)
        assertEquals(true, page.fullPage)
        page.isolatedPage = true
        page.shiftedPage = true
        page.resetForReplacement()
        assertEquals(false, page.fullPage || page.hasSplitPage || page.isolatedPage || page.shiftedPage)
    }

    @Test
    fun nextHalfIsSelectableWhileTheHolderStillAwaitsTheSharedBitmap() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val book = chapter(4, 3)
            setChapters(ViewerChapters(book, prev, next), false)
            val target = book.pages!![1]
            target.status = Page.State.Ready
            target.stream = { byteArrayOf().inputStream() }
            onPageSplit(book.first, InsertPage(book.first))
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === book.first }
            assertEquals(target, secondSplitNeighbour(book.first, true))
            val cache = PagerPreparedCache(splitSide = { if (rtl) Side.RIGHT else Side.LEFT }, enhancementKey = { "gray" })
            cache.retainSplitHistory(SplitHistory.FULL)
            val key = cache.key(target, null)
            val started = cache.generation
            val pending = CompletableDeferred<PagerPreparedPage?>()
            assertEquals(null, cache.beginInFlight(key, "gray", pending))
            val waiter = cache.beginInFlight(key, "gray", CompletableDeferred())
            runTest {
                val source = Buffer().write("ffd8ffd9".decodeHex())
                PagerPagePreparer.confirmSpread(target, source, true, 4992, 3328) {
                    if (cache.canPublishSplitAhead(target, currentChapter, key, "gray", started) && canSplit(target)) {
                        onPageSplit(target, InsertPage(target))
                    }
                }
                assertEquals(4L, source.size)
                assertEquals(false, waiter?.isCompleted)
                val position = joinedItems.indexOfFirst { it.first === target }
                val step = if (rtl) -1 else 1
                assertEquals(target, (joinedItems[position + step].first as? InsertPage)?.parent)
                assertEquals(book.last, joinedItems[position + 2 * step].first)
                cache.endInFlight(key, "gray")
            }
        }
    }

    @Test
    fun readAheadCannotPublishAStaleSplitAfterSettingsTrimOrReplacement() {
        val page = current.first.apply {
            status = Page.State.Ready
            stream = { byteArrayOf().inputStream() }
        }
        val cache = PagerPreparedCache(splitSide = { Side.LEFT }, enhancementKey = { "gray" })
        cache.retainSplitHistory(SplitHistory.FULL)
        val key = cache.key(page, null)
        val started = cache.generation
        assertEquals(true, cache.canPublishSplitAhead(page, current, key, "gray", started))
        assertEquals(false, cache.canPublishSplitAhead(page, next, key, "gray", started))
        assertEquals(false, cache.canPublishSplitAhead(page, current, key, "old", started))
        page.status = Page.State.Queue
        assertEquals(false, cache.canPublishSplitAhead(page, current, key, "gray", started))
        page.status = Page.State.Ready
        cache.clear()
        cache.retainSplitHistory(SplitHistory.FULL)
        assertEquals(false, cache.canPublishSplitAhead(page, current, key, "gray", started))
        cache.beginLayoutChange()
        cache.finishLayoutChange()
        cache.retainSplitHistory(SplitHistory.FULL)
        assertEquals(false, cache.canPublishSplitAhead(page, current, key, "gray", cache.generation))
        val latest = cache.key(page, null)
        page.resetForReplacement()
        page.stream = { byteArrayOf().inputStream() }
        page.status = Page.State.Ready
        assertEquals(false, cache.canPublishSplitAhead(page, current, latest, "gray", cache.generation))
    }

    @Test
    fun onlyWideFirstHalvesWithACompleteTrailerAreAnnouncedBeforeDecode() = runTest {
        val jpeg = Buffer().write("ffd8ffd9".decodeHex())
        val png = Buffer().write("89504e470000000049454e44ae426082".decodeHex())
        var announced = 0
        val announce: suspend () -> Unit = { announced++ }
        val page = current.first
        PagerPagePreparer.confirmSpread(page, jpeg, true, 300, 300, announce)
        PagerPagePreparer.confirmSpread(page, jpeg, true, 300, 0, announce)
        PagerPagePreparer.confirmSpread(page, Buffer(), true, 400, 300, announce)
        PagerPagePreparer.confirmSpread(page, png, true, 400, 300, announce)
        PagerPagePreparer.confirmSpread(page, jpeg, false, 400, 300, announce)
        PagerPagePreparer.confirmSpread(InsertPage(page), jpeg, true, 400, 300, announce)
        assertEquals(0, announced)
        PagerPagePreparer.confirmSpread(page, png, false, 400, 300, announce)
        assertEquals(1, announced)
    }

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
    fun returningThroughTheTransitionCanWaitForTheActualLastImageOfAShortBook() {
        for (rtl in listOf(false, true)) for (length in listOf(1, 5)) withAdapter(rtl) { viewer ->
            val previous = chapter(1, length)
            setChapters(ViewerChapters(current, previous, next), true)
            val transition = joinedItems.first { it.first is ChapterTransition.Prev }.first
            val last = previous.last
            assertEquals(last, unresolvedPrevious(transition, last))
            assertEquals(null, unresolvedPrevious(transition, next.last))
            assertEquals(null, unresolvedPrevious(transition, chapter(1, length).last))
            assertEquals(null, unresolvedPrevious(ChapterTransition.Next(current, previous), last))
            if (length > 1) assertEquals(null, unresolvedPrevious(transition, previous.first))

            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === last }
            val installed = ViewerChapters(previous, null, current)
            setChapters(installed, false)
            // The original page may be portrait. Rebuilding the same book cannot create a half.
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === last }
            setChapters(installed, false)
            assertEquals(emptyList<InsertPage>(), halves())
            assertEquals(null, unresolvedPrevious(transition, last))
            val half = InsertPage(last)
            onPageSplit(last, half)
            val physical = joinedItems.indexOfFirst { it.first === last }
            assertEquals(half, joinedItems[physical + if (rtl) -1 else 1].first)
            verify(exactly = 0) { viewer.moveToPage(any()) }
        }
    }

    @Test
    fun aLatePreviousBookInsertCannotMoveTheReaderAfterLeavingAndIsReadyOnReturn() {
        for (rtl in listOf(false, true)) withAdapter(rtl) { viewer ->
            val last = prev.last
            assertEquals(last, unresolvedPrevious(current.first, last))
            assertEquals(null, unresolvedPrevious(current.last, last))
            assertEquals(null, unresolvedPrevious(current.first, next.last))
            assertEquals(null, unresolvedPrevious(current.first, prev.first))
            val previousWindow = ViewerChapters(prev, null, current)
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === last }
            setChapters(previousWindow, false)
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === current.first }
            setChapters(window, false)
            val half = InsertPage(last)
            onPageSplit(last, half)
            assertEquals(emptyList<InsertPage>(), halves())
            assertEquals(null, unresolvedPrevious(current.first, last))
            verify(exactly = 0) { viewer.moveToPage(any()) }
            every { viewer.pager.currentItem } returns joinedItems.indexOfFirst { it.first === last }
            setChapters(previousWindow, false)
            verify(exactly = 1) { viewer.moveToPage(half) }
        }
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
