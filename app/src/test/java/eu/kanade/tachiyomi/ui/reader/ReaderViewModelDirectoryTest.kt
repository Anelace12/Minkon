package eu.kanade.tachiyomi.ui.reader

import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderViewModelDirectoryTest {
    private fun chapter(index: Long) = ReaderChapter(ChapterImpl().apply {
        id = index
        url = "komga://book/account/$index"
        name = "Volume $index"
    })

    private val current = chapter(1)
    private val next = chapter(2)
    private val initial = ViewerChapters(current, null, next)
    private val loaded = ReaderChapter.State.Loaded(listOf(ReaderPage(0)))
    private val state = MutableStateFlow(ReaderViewModel.State()).apply { installViewer(initial) }

    @Test
    fun rotationKeepsOneOpeningAndDeliversItsResultToTheNewActivity() = runBlocking {
        val opening = ReaderOpening(this)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val failure = IllegalStateException("opening failed")
        val old = launch {
            opening.await {
                started.complete(Unit)
                release.await()
                Result.failure(failure)
            }
            error("Delivered to destroyed activity")
        }
        started.await()
        old.cancelAndJoin()
        assertFalse(opening.delivered)
        release.complete(Unit)
        val result = opening.await { error("Duplicate load after rotation") }
        assertSame(failure, result.exceptionOrNull())
        assertTrue(opening.delivered)
    }

    @Test
    fun finishCancelsOpeningAndRecyclesUninstalledLoader() = runBlocking {
        val opening = ReaderOpening(this)
        val book = chapter(3)
        val loader = mockk<PageLoader>(relaxed = true)
        val started = CompletableDeferred<Unit>()
        val waiter = launch {
            opening.await {
                opening.withChapter(book) {
                    book.pageLoader = loader
                    book.state = loaded
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
        }
        started.await()
        opening.close()
        waiter.join()
        assertTrue(waiter.isCancelled)
        assertFalse(opening.delivered)
        assertThrows(CancellationException::class.java) { opening.requireOpen() }
        assertEquals(ReaderChapter.State.Wait, book.state)
        verify(exactly = 1) { loader.recycle() }
    }

    @Test
    fun installedLoaderBelongsToViewerUntilItIsCleared() = runBlocking {
        val opening = ReaderOpening(this)
        val book = chapter(3)
        opening.withChapter(book) {
            book.state = loaded
            opening.requireOpen()
            state.installViewer(ViewerChapters(book, null, null))
        }
        opening.close()
        assertSame(loaded, book.state)
        state.value.viewerChapters!!.unref()
        assertEquals(ReaderChapter.State.Wait, book.state)
    }

    @Test
    fun removingPreloadingNeighborKeepsItAliveOnlyUntilItsRequestReturns() = runBlocking {
        current.state = loaded
        val replacement = chapter(3)
        state.value.viewerChapters.preloadNeighbor(next) {
            next.state = ReaderChapter.State.Loading
            state.installViewer(ViewerChapters(current, null, replacement), emptyMap())
            assertEquals(ReaderChapter.State.Loading, next.state)
            next.state = loaded
        }
        assertEquals(ReaderChapter.State.Wait, next.state)
        assertSame(loaded, current.state)
        assertSame(replacement, state.value.viewerChapters?.nextChapter)
        assertEquals(1, state.value.chapterListRevision)
        state.value.viewerChapters.preloadNeighbor(next) { error("Stale neighbor reloaded") }
        state.value.viewerChapters.preloadNeighbor(chapter(3)) { error("Equal but detached neighbor reloaded") }
        state.value.viewerChapters!!.unref()
        assertEquals(ReaderChapter.State.Wait, current.state)
    }

    @Test
    fun directoryTapWaitsForPreloadAndRetainsItsPagesWhenSwitching() = runBlocking {
        var activated = false
        initial.preloadNeighbor(next) {
            next.state = ReaderChapter.State.Loading
            initial.preloadNeighbor(next) { error("Duplicate preload") }
            val selection = launch(start = CoroutineStart.UNDISPATCHED) {
                next.loadKomgaPages {
                    assertSame(loaded, next.state)
                    activated = true
                }
                state.installViewer(ViewerChapters(next, current, null))
            }
            assertFalse(activated)
            next.state = loaded
            selection.join()
        }
        assertTrue(activated)
        assertSame(next, state.value.currentChapter)
        assertSame(loaded, next.state)
        state.value.viewerChapters!!.unref()
        assertEquals(ReaderChapter.State.Wait, next.state)
    }

    @Test
    fun cancellationBetweenEnteringLoadingAndIoDispatchAllowsRetry() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                initial.preloadNeighbor(next) {
                    next.state = ReaderChapter.State.Loading
                    throw CancellationException()
                }
            }
        }
        assertEquals(ReaderChapter.State.Wait, next.state)
        runBlocking { initial.preloadNeighbor(next) { next.state = loaded } }
        assertSame(loaded, next.state)
        initial.unref()
        assertEquals(ReaderChapter.State.Wait, next.state)
    }
}
