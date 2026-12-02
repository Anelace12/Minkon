package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.ui.reader.chapter.chapterDirectoryPosition
import eu.kanade.tachiyomi.ui.reader.chapter.chapterProgressPage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.BookmarkItem
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.BookmarkRepository

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPageBookmarksTest {
    @Test
    fun delayedAddThenTogglePublishesCommittedChangesInTapOrder() = runTest {
        val saved = MutableStateFlow(emptyList<BookmarkItem>())
        val bookmark = mockk<BookmarkItem>()
        val release = CompletableDeferred<Unit>()
        val repository = mockk<BookmarkRepository> {
            every { observeBookmarksByChapter(8L) } returns saved
            coEvery { addBookmark(8L, 4) } coAnswers {
                release.await()
                saved.value = listOf(bookmark)
            }
            coEvery { isPageBookmarked(8L, 4) } answers { saved.value.isNotEmpty() }
            coEvery { removeBookmarkAtPage(8L, 4) } coAnswers { saved.value = emptyList() }
        }
        val bookmarks = ReaderPageBookmarks(repository, ReaderProgressWrites(this, StandardTestDispatcher(testScheduler)))
        val seen = mutableListOf<List<BookmarkItem>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { bookmarks.observe(8L).toList(seen) }
        bookmarks.add(8L, 4)
        bookmarks.toggle(8L, 4)
        runCurrent()
        assertEquals(listOf(emptyList<BookmarkItem>()), seen)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(emptyList(), listOf(bookmark), emptyList()), seen)
    }

    @Test
    fun rapidChapterStarTapsPersistInOrderWithThePageAtTheTap() = runTest {
        val writes = ReaderProgressWrites(this, StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<Unit>()
        val saved = mutableListOf<ChapterUpdate>()
        writes.submitChapterBookmark(8L, bookmarked = true, page = 4L) { update ->
            release.await()
            saved.add(update)
        }
        writes.submitChapterBookmark(8L, bookmarked = false, page = 5L) { saved.add(it) }
        writes.submitChapterBookmark(8L, bookmarked = true, page = 6L) { saved.add(it) }

        runCurrent()
        assertEquals(emptyList<ChapterUpdate>(), saved)
        release.complete(Unit)
        runCurrent()

        assertEquals(listOf(true, false, true), saved.map { it.bookmark })
        assertEquals(listOf(4L, 0L, 6L), saved.map { it.bookmarkPage })
    }

    @Test
    fun staleDirectoryResponseDoesNotDisplaceAcknowledgedOrStillPendingLocalProgress() {
        val remote = Position(5)
        val beforeFetch = BookProgress(baseline = remote)
        val acknowledged = BookProgress(baseline = Position(6))
        assertEquals(Position(6), chapterDirectoryPosition(remote, beforeFetch, acknowledged))

        val conflicted = acknowledged.copy(pending = Position(7), conflict = Position(9))
        assertEquals(Position(7), chapterDirectoryPosition(remote, beforeFetch, conflicted))
        assertEquals(Position(6), chapterDirectoryPosition(remote, beforeFetch, beforeFetch.copy(sending = Position(6))))
    }

    @Test
    fun directoryUsesServerPositionWhenLocalProgressHasNotChanged() {
        val unchanged = BookProgress(baseline = Position(10, completed = true))
        assertEquals(Position(), chapterDirectoryPosition(Position(), unchanged, unchanged))
        assertEquals(Position(8), chapterDirectoryPosition(Position(8), null, unchanged))
    }

    @Test
    fun directoryUsesVisiblePageThenKomgaProgressThenStoredZeroBasedIndex() {
        assertEquals(1, chapterProgressPage(1, 8, 3, false, 20))
        assertEquals(8, chapterProgressPage(null, 8, 3, false, 20))
        assertEquals(4, chapterProgressPage(null, null, 3, false, 0))
        assertEquals(20, chapterProgressPage(null, null, 0, true, 20))
        assertEquals(20, chapterProgressPage(22, null, 0, false, 20))
        assertNull(chapterProgressPage(null, null, 0, false, 20))
        assertNull(chapterProgressPage(null, 0, 3, false, 20))
    }
}
