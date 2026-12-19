package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.BookProgress
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RenderedPageProgressTest {
    private val progress = RenderedPageProgress()
    private val pages = chapterPages()

    @Test
    fun recoveredEditionInTheSamePageSlotNeedsItsOwnDraw() {
        val page = pages[2]
        progress.select(page, null)
        assertEquals(Position(3), progress.render(page, null))
        page.resetForReplacement()
        assertNull(progress.visiblePosition(page))
        assertNull(progress.select(page, null))
        assertEquals(Position(3), progress.render(page, null))

        // The same check is needed for a neighbor that finished before selection.
        val next = pages[3]
        assertNull(progress.render(next, null))
        next.resetForReplacement()
        assertNull(progress.select(next, null))
        assertEquals(Position(4, true), progress.render(next, null))
    }

    @Test
    fun aReplacedHalfCannotConfirmAServerJumpOrFinishTheOldSpread() {
        val first = pages[2]
        val last = pages[3]
        progress.render(first, last)
        last.resetForReplacement()
        assertNull(progress.select(first, last))
        assertNull(progress.displayedSecond(first))
        val expected = BookProgress(baseline = Position(4))
        assertNull(progress.requestServer(last, expected))
        assertNull(progress.confirmServer(first))
        assertNull(progress.render(first, null))
        assertNull(progress.confirmServer(first))
        assertEquals(Position(4, true), progress.render(first, last))
        assertEquals(expected, progress.confirmServer(first))
        first.resetForReplacement()
        assertNull(progress.visiblePosition(first))
        assertNull(progress.displayedSecond(first))
    }

    @Test
    fun switchingHalvesOnlyWritesOnceButReturningFromAnotherPageWritesAgain() {
        val half = InsertPage(pages[2])
        for (page in listOf(pages[2], half, pages[3])) progress.render(page, null)
        progress.select(pages[2], null)
        progress.select(half, null) // Superseded the first half before it drew.
        assertEquals(false, progress.repeatedSplitDraw(half))
        progress.select(pages[2], null)
        assertEquals(true, progress.repeatedSplitDraw(pages[2]))
        progress.select(half, null)
        assertEquals(true, progress.repeatedSplitDraw(half))
        progress.select(pages[3], null)
        assertEquals(false, progress.repeatedSplitDraw(pages[3]))
        progress.select(half, null)
        assertEquals(false, progress.repeatedSplitDraw(half))
        progress.select(pages[2], pages[3])
        assertEquals(false, progress.repeatedSplitDraw(pages[2]))
    }

    @Test
    fun backtrackingToAReadySplitHalfReopensItsPhysicalPage() {
        val half = InsertPage(pages[2])
        progress.select(pages[3], null)
        assertEquals(Position(4, true), progress.render(pages[3], null))
        assertNull(progress.render(half, null))
        assertEquals(Position(3), progress.select(half, null))
        assertEquals(Position(3), progress.visiblePosition(half))
        assertNull(progress.visiblePosition(pages[3]))
    }

    @Test
    fun splitHalfNeedsItsOwnDrawAndItsOriginalEdition() {
        val half = InsertPage(pages[2])
        progress.render(pages[2], null)
        assertNull(progress.select(half, null))
        assertEquals(Position(3), progress.render(half, null))
        progress.invalidate(half)
        assertNull(progress.visiblePosition(half))

        val chapter = half.chapter
        chapter.state = ReaderChapter.State.Loaded(List(4) { ReaderPage(it).apply { this.chapter = chapter } })
        assertNull(progress.render(half, null))
        assertNull(progress.visiblePosition(half))
    }

    @Test
    fun processRestoreCannotTurnAClampedShortEditionIntoABackwardSeek() {
        for (index in 2L..3L) {
            val end = longArrayOf(10, index, 4)
            assertEquals(11, restoredPageIndex(end, 10, false) { Position(12) })
            assertEquals(index.toInt(), restoredPageIndex(end, 10, false) { Position(4) })
            assertNull(restoredPageIndex(end, 10, true) { error("Incognito") })
        }
        assertEquals(2, restoredPageIndex(longArrayOf(10, 2, 0), 10, false) { error("Ordinary page") })
    }

    @Test
    fun restoredPageNeedsTheSameChapterAndNoIncognitoSession() {
        val saved = longArrayOf(10, 5)
        assertEquals(5, restoredPageIndex(saved, 10, incognito = false))
        assertNull(restoredPageIndex(saved, 11, incognito = false))
        assertNull(restoredPageIndex(saved, 10, incognito = true))
        assertNull(restoredPageIndex(null, 10, incognito = false))
    }

    @Test
    fun lastPageOfAnotherEditionIsNotAnAutomaticCompletion() {
        val last = Position(4, completed = true)
        assertEquals(Position(4), last.komgaFinish(16, BookProgress(Position(3))))
        assertEquals(Position(4), last.komgaFinish(2, BookProgress(Position(3))))
        assertEquals(last, last.komgaFinish(4, BookProgress(Position(3))))
        assertEquals(last, last.komgaFinish(0, BookProgress(Position(3))))
        assertEquals(last, last.komgaFinish(16, BookProgress(Position(16, true), catalogOnly = true)))
        assertNull(last.komgaFinish(16, BookProgress(Position(6), catalogOnly = true)))
        assertNull(last.komgaFinish(4, BookProgress(Position(3), pending = Position(16))))
    }

    @Test
    fun lateImageFromReplacedPageListCannotCommitTheOldLastPage() {
        val old = pages.last()
        val chapter = old.chapter
        progress.select(old, null)
        val replacement = List(16) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(replacement)
        assertNull(progress.render(old, null))
        assertNull(progress.select(replacement[3], null))
        assertEquals(Position(4), progress.render(replacement[3], null))
    }

    @Test
    fun cancellationBeforeDrawingDropsTheOldCandidateAndPermitsRetry() {
        progress.select(pages[1], null)
        val pending = progress.render(pages[1], null)
        assertEquals(Position(2), pending)
        progress.select(pages[2], null)
        assertNull(progress.visiblePosition(pages[1]))
        progress.invalidate(pages[1])
        progress.select(pages[1], null)
        assertEquals(pending, progress.render(pages[1], null))
    }

    @Test
    fun serverJumpRequiresTheExactSelectedAndRenderedPageIncludingTheSecondHalf() {
        val choice = BookProgress(Position(1), Position(3), Position(2))
        progress.select(pages[2], null)
        progress.render(pages[2], null)
        assertNull(progress.requestServer(pages[1], choice))
        progress.render(pages[1], null) // unrelated preload
        progress.select(pages[0], pages[1])
        progress.render(pages[0], null)
        assertNull(progress.confirmServer(pages[0]))
        progress.invalidate(pages[0])
        assertNull(progress.confirmServer(pages[0]))
        progress.render(pages[0], pages[1])
        assertEquals(choice, progress.confirmServer(pages[0]))
        assertNull(progress.confirmServer(pages[0]))
    }

    @Test
    fun onlyTheRequestedSecondPageBlocksAPreparedPreviewAndItsRetry() {
        val (first, second, local) = pages
        val choice = BookProgress(Position(1), Position(3), Position(2))
        progress.select(local, null)
        progress.render(local, null)
        progress.render(first, null)
        assertEquals(false, progress.waitingForServerSecond(second, null))
        progress.requestServer(second, choice)
        // A prepared holder can be inspected before the selection callback arrives.
        assertEquals(true, progress.waitingForServerSecond(second, null))
        assertEquals(false, progress.waitingForServerSecond(chapterPages()[1], null))
        assertNull(progress.select(first, second))
        assertNull(progress.confirmServer(first))

        progress.invalidate(first) // Transport error on the second image.
        assertEquals(true, progress.waitingForServerSecond(second, null))
        assertNull(progress.render(first, null))
        assertNull(progress.confirmServer(first))
        assertEquals(true, progress.waitingForServerSecond(second, null))
        assertEquals(false, progress.waitingForServerSecond(second, second))
        assertEquals(Position(1), progress.render(first, second))
        assertEquals(choice, progress.confirmServer(first))
        assertEquals(false, progress.waitingForServerSecond(second, null))
    }

    @Test
    fun reopeningWhileWebtoonScrollIsPendingIgnoresTheAbandonedImageUntilReselection() {
        val local = pages[0]
        val remote = pages[2]
        val choice = BookProgress(Position(1), Position(1), Position(3))
        progress.select(local, null)
        assertEquals(Position(1), progress.render(local, null))
        assertNull(progress.requestServer(remote, choice))
        assertNull(progress.select(remote, null))
        assertEquals(remote, progress.cancelServer())
        // RecyclerView has not dispatched the scroll back to the local page yet.
        assertNull(progress.render(remote, null))
        assertNull(progress.visiblePosition(remote))
        assertNull(progress.confirmServer(remote))
        assertEquals(Position(1), progress.select(local, null))
        assertNull(progress.render(remote, null))
        assertEquals(Position(3), progress.select(remote, null))
        assertNull(progress.confirmServer(remote))
    }

    @Test
    fun reopeningOrLeavingTheChoiceAllowsOtherPreviewsAndIgnoresTheLateSpread() {
        val (first, second, local, other) = pages
        val choice = BookProgress(Position(1), Position(3), Position(2))
        progress.select(local, null)
        progress.render(local, null)
        progress.requestServer(second, choice)
        progress.select(first, second)
        assertNull(progress.render(first, null))
        assertEquals(second, progress.cancelServer())
        assertNull(progress.cancelServer())
        progress.select(local, null)
        assertEquals(false, progress.waitingForServerSecond(second, null))
        assertNull(progress.render(first, second))
        assertNull(progress.confirmServer(first))
        assertEquals(Position(3), progress.visiblePosition(local))

        progress.invalidate(first)
        progress.requestServer(second, choice)
        progress.select(first, second)
        progress.select(other, null) // A fast turn abandons the remote jump.
        assertEquals(false, progress.waitingForServerSecond(second, null))
        assertNull(progress.render(first, second))
        assertNull(progress.confirmServer(first))
        assertNull(progress.cancelServer())
    }

    @Test
    fun aServerJumpToTheFirstPageCanStillUseTheOrdinaryPreview() {
        val (first, second) = pages
        val choice = BookProgress(Position(2), Position(3), Position(1))
        progress.requestServer(first, choice)
        progress.select(first, second)
        assertEquals(false, progress.waitingForServerSecond(second, null))
        assertEquals(Position(1), progress.render(first, null))
        assertEquals(choice, progress.confirmServer(first))
    }

    @Test
    fun serverChoiceOnAnAlreadyVisibleSpreadNeedsNoNewLoadCallback() {
        val choice = BookProgress(Position(1), Position(3), Position(2))
        progress.render(pages[0], pages[1])
        progress.select(pages[0], pages[1])
        assertEquals(pages[0], progress.requestServer(pages[1], choice))
        assertEquals(choice, progress.confirmServer(pages[0]))
    }

    @Test
    fun abandonedServerJumpCannotCommitAfterAnotherPageOrChapterIsSelected() {
        val choice = BookProgress(Position(1), Position(3), Position(2))
        for (replacement in listOf(pages[2], chapterPages()[1])) {
            progress.requestServer(pages[1], choice)
            progress.select(pages[1], null)
            progress.select(replacement, null)
            progress.render(pages[1], null)
            assertNull(progress.confirmServer(replacement))
            progress.select(pages[1], null)
            assertNull(progress.confirmServer(pages[1]))
        }
    }

    @Test
    fun failedOrSupersededToolbarSwitchCannotRewindTheVisibleChapter() {
        val old = pages.first().chapter
        val next = chapterPages().first().chapter
        assertNull(firstPageAfterSwitch(old, null, old))
        assertNull(firstPageAfterSwitch(old, old, old))
        assertNull(firstPageAfterSwitch(old, next, old))
        assertNull(firstPageAfterSwitch(old, next, chapterPages().first().chapter))
        assertEquals(next.pages!!.first(), firstPageAfterSwitch(old, next, next))
    }

    private fun chapterPages(size: Int = 4): List<ReaderPage> {
        val chapter = ReaderChapter(mockk<Chapter>())
        val pages = List(size) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        return pages
    }

    @Test
    fun firstHalfPreviewPreservesPageSixWithoutCountingAnUnseenPage() {
        val book = chapterPages(24)
        val first = book[4]
        val second = book[5]
        progress.select(first, second)
        val preview = requireNotNull(progress.render(first, null))
        val candidate = progress.anchorSecondNumber(first)
        assertNull(progress.displayedSecond(first))
        assertEquals(Position(5), preview)
        assertEquals(Position(6), preview.preservingAnchor(candidate, BookProgress(baseline = Position(6))))
        assertEquals(Position(6), preview.preservingAnchor(candidate, BookProgress(Position(3), Position(6))))
        assertEquals(Position(5), preview.preservingAnchor(candidate, BookProgress(Position(3))))
        assertEquals(Position(5), preview.preservingAnchor(candidate, BookProgress(Position(6), Position(4))))
        assertNull(progress.render(first, second))
        assertEquals(second, progress.displayedSecond(first))
        assertEquals(6, progress.anchorSecondNumber(first))
    }

    @Test
    fun singlePageAndUnrelatedOrIsolatedPagesDoNotKeepANeighborAnchor() {
        val first = pages[0]
        val second = pages[1]
        progress.render(first, null)
        for (other in listOf(null, chapterPages()[1], pages[2])) {
            progress.select(first, other)
            assertNull(progress.anchorSecondNumber(first))
        }
        progress.select(first, second)
        first.isolatedPage = true
        assertNull(progress.anchorSecondNumber(first))
        first.isolatedPage = false
        progress.invalidate(first)
        assertNull(progress.anchorSecondNumber(first))
        assertEquals(Position(4, true), Position(4, true).preservingAnchor(4, BookProgress(Position(4))))
    }

    @Test
    fun lateSecondPageUpdatesTheDisplayWithoutSavingTheSameAnchorTwice() {
        val ends = mutableListOf<Int>()
        val progress = RenderedPageProgress { page, end ->
            assertEquals(pages.first(), page)
            ends.add(end)
        }
        progress.select(pages[0], pages[1])
        assertEquals(Position(1), progress.render(pages[0], null))
        assertNull(progress.render(pages[0], chapterPages()[1]))
        assertNull(progress.render(pages[2], pages[3]))
        assertEquals(emptyList<Int>(), ends)
        assertNull(progress.render(pages[0], pages[1]))
        assertNull(progress.render(pages[0], pages[1]))
        assertEquals(listOf(2), ends)
        assertNull(progress.render(pages[0], null))
        assertEquals(listOf(2, 1), ends)
        progress.invalidate(pages[0])
        assertNull(progress.visiblePosition(pages[0]))
    }

    @Test
    fun previewOfClampedLastSpreadCannotEraseAnUnfinishedLongerEdition() {
        progress.select(pages[2], pages[3])
        val preview = requireNotNull(progress.render(pages[2], null))
        val anchor = progress.anchorSecondNumber(pages[2])
        assertEquals(4, anchor)
        val complete = requireNotNull(progress.render(pages[2], pages[3]))
        for (prior in listOf(
            BookProgress(Position(12)),
            BookProgress(Position(2), pending = Position(12)),
            BookProgress(Position(12), catalogOnly = true),
        )) {
            assertNull(preview.preservingAnchor(anchor, prior, pages.size))
            assertNull(complete.komgaFinish(4, prior))
            assertNull(complete.komgaFinish(16, prior))
            assertEquals(Position(3), preview.preservingAnchor(anchor, prior, 16))
        }
        assertEquals(Position(4), preview.preservingAnchor(anchor, BookProgress(Position(4)), pages.size))
        assertEquals(Position(3), preview.preservingAnchor(anchor, BookProgress(Position(2)), pages.size))
    }

    @Test
    fun previewOfLastSpreadWaitsForTheActualSecondImageAndAcceptsRetry() {
        assertNull(progress.select(pages[2], pages[3]))
        assertEquals(Position(3), progress.render(pages[2], null))
        progress.invalidate(pages[2])
        assertNull(progress.select(pages[2], pages[3]))
        progress.deselect()
        assertNull(progress.render(pages[2], pages[3]))
        assertEquals(Position(4, completed = true), progress.select(pages[2], pages[3]))
        assertNull(progress.render(pages[2], pages[3]))
    }

    @Test
    fun preloadedLastSpreadOnlyCompletesWhenSelectedAndBacktrackingReopensIt() {
        assertNull(progress.render(pages[2], pages[3]))
        assertEquals(Position(4, completed = true), progress.select(pages[2], pages[3]))
        assertNull(progress.select(pages[0], pages[1]))
        assertNull(progress.render(pages[2], pages[3]))
        assertEquals(Position(1), progress.render(pages[0], pages[1]))
        assertEquals(Position(4, completed = true), progress.select(pages[2], pages[3]))
    }

    @Test
    fun singlePageOrOtherChapterCannotCompleteTheSelectedSpread() {
        progress.select(pages[2], pages[3])
        assertEquals(Position(3), progress.render(pages[2], chapterPages().last()))
        assertNull(progress.render(pages[3], null))
        assertEquals(Position(4, completed = true), progress.select(pages[3], null))
        assertEquals(Position(3), progress.select(pages[2], null))
    }
}
