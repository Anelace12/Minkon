package eu.kanade.tachiyomi.ui.reader

import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.components.previewItemSize
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.BookmarkPage
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.State
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderMenuPageTest {
    private val old = BookmarkPage(12, 31)
    private val next = BookmarkPage(13, 31)
    private val initial = State(viewerChapters = chapters(12), currentPage = 32, bookmarkPage = old)

    @Test
    fun allPreviewTilesFitAfterPaddingAndGaps() {
        assertEquals(88.dp, previewItemSize(320.dp, 3))
        assertEquals(144.dp, previewItemSize(640.dp, 4))
        assertEquals(160.dp, previewItemSize(720.dp, 3))
    }

    @Test
    fun directorySwitchWithDelayedFirstDrawRejectsOldBookmarksEvenAtIdenticalPageNumbers() {
        val waiting = initial.copy(viewerChapters = chapters(13))
        assertNull(waiting.activeBookmarkPage)
        assertFalse(waiting.canJumpFrom(old, 5))
        assertFalse(waiting.canJumpFrom(null, 5))
        val ready = waiting.copy(bookmarkPage = next)
        assertEquals(next, ready.activeBookmarkPage)
        assertFalse(ready.canJumpFrom(old, 5))
        assertTrue(ready.canJumpFrom(next, 5))
    }

    @Test
    fun swipeDrawingANewSpreadBeforeChapterInstallationKeepsItsAnchor() {
        val drawn = initial.copy(bookmarkPage = next, currentPageEnd = 33)
        assertNull(drawn.activeBookmarkPage)
        assertFalse(drawn.canJumpFrom(next, 5))
        val installed = drawn.copy(viewerChapters = chapters(13))
        assertEquals(next, installed.activeBookmarkPage)
        assertEquals(33, installed.currentPageEnd)
        assertTrue(installed.canJumpFrom(next, 63))
    }

    @Test
    fun stalePageCallbacksAndOutOfRangeBookmarksCannotSeek() {
        assertFalse(initial.canJumpFrom(old.copy(index = 30), 5))
        assertFalse(initial.canJumpFrom(old, -1))
        assertFalse(initial.canJumpFrom(old, 64))
        assertTrue(initial.canJumpFrom(old, 0))
        assertNull(initial.copy(currentPage = 33).activeBookmarkPage)
        assertNull(initial.copy(viewerChapters = chapters(12, 16)).activeBookmarkPage)
    }

    private fun chapters(chapterId: Long, count: Int = 64): ViewerChapters {
        val chapter = ReaderChapter(mockk<Chapter> { every { id } returns chapterId })
        chapter.state = ReaderChapter.State.Loaded(List(count) { ReaderPage(it).also { page -> page.chapter = chapter } })
        return ViewerChapters(chapter, null, null)
    }
}
