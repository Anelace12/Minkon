package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.BookProgress
import eu.kanade.tachiyomi.data.database.models.Chapter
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
    fun restoredPageNeedsTheSameChapterAndNoIncognitoSession() {
        val saved = longArrayOf(10, 5)
        assertEquals(5, restoredPageIndex(saved, 10, incognito = false))
        assertNull(restoredPageIndex(saved, 11, incognito = false))
        assertNull(restoredPageIndex(saved, 10, incognito = true))
        assertNull(restoredPageIndex(null, 10, incognito = false))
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

    private fun chapterPages(): List<ReaderPage> {
        val chapter = ReaderChapter(mockk<Chapter>())
        val pages = List(4) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        return pages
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
