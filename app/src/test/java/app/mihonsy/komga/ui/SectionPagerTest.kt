package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class SectionPagerTest {
    private fun books(page: Int, vararg ids: String) = SectionPage(
        HomeSectionContent(books = ids.map { BookDto(it, it) }), page, 2, 3,
    )

    @Test
    fun series201IsFetchedOnlyOnDemandAndFailedAppendRetriesJustThatPage() = runTest {
        val pager = SectionPager()
        val calls = mutableListOf<Int>()
        val fetch: suspend (Int) -> SectionPage = { page ->
            calls += page
            if (calls.size == 2) throw IOException()
            val ids = if (page == 0) 1..200 else 201..201
            SectionPage(HomeSectionContent(series = ids.map { SeriesDto("$it", "$it") }), page, 2, 201)
        }
        pager.load(fetch) { it }
        assertEquals(listOf(0), calls)
        assertTrue(pager.hasMore)
        assertEquals(200, pager.loadedCount)
        assertEquals(201L, pager.total)
        assertFalse(pager.canSelectAll)
        pager.more()
        pager.more()
        assertEquals(1, pager.revision)
        pager.load(fetch) { it }
        assertNotNull(pager.error)
        assertTrue(pager.appendFailed)
        assertEquals(200, pager.content.series.size)
        pager.retry()
        pager.load(fetch) { it }
        assertNull(pager.error)
        assertEquals("201", pager.content.series.last().id)
        assertTrue(pager.canSelectAll)
        assertFalse(pager.hasMore)
        assertEquals(listOf(0, 1, 1), calls)
    }

    @Test
    fun refreshKeepsTheSelectedSecondPageUntilEveryRequestedPageIsReady() = runTest {
        val pager = SectionPager()
        val fetch: suspend (Int) -> SectionPage = { if (it == 0) books(0, "a", "b") else books(1, "c") }
        pager.load(fetch) { it }
        pager.more()
        pager.load(fetch) { it }
        val release = CompletableDeferred<Unit>()
        pager.refresh()
        val refresh = launch(start = CoroutineStart.UNDISPATCHED) {
            pager.load({ page ->
                if (page == 0) books(0, "x", "b") else {
                    release.await()
                    books(1, "c")
                }
            }) { it }
        }
        assertFalse(pager.canEdit)
        assertEquals(listOf("a", "b", "c"), pager.content.books.map { it.id })
        release.complete(Unit)
        refresh.join()
        assertTrue(pager.canEdit)
        assertEquals(listOf("x", "b", "c"), pager.content.books.map { it.id })
    }

    @Test
    fun repeatedOrShiftedPagesCannotChangeTheSelectionScope() = runTest {
        for (invalid in listOf(
            books(0, "x"), books(1, "a"), books(1), books(1, "c").copy(totalElements = 2),
            books(1, "c", "d"), books(1, "c", "d").copy(totalElements = 4),
        )) {
            val pager = SectionPager()
            pager.load({ books(0, "a", "b") }) { it }
            pager.more()
            pager.load({ invalid }) { it }
            assertNotNull(pager.error)
            assertFalse(pager.appendFailed)
            assertFalse(pager.canEdit)
            assertEquals(listOf("a", "b"), pager.content.books.map { it.id })
            pager.retry()
            pager.load({ page ->
                assertEquals(0, page)
                books(0, "x", "a")
            }) { it }
            assertEquals(listOf("x", "a"), pager.content.books.map { it.id })
        }
    }

    @Test
    fun rowsWithNoPaginationMetadataCannotAuthorizeSelectAll() = runTest {
        val pager = SectionPager()
        pager.load({ books(0, "a").copy(totalElements = 0, totalPages = 0) }) { it }
        assertNotNull(pager.error)
        assertFalse(pager.canSelectAll)
        assertFalse(pager.canEdit)
        pager.retry()
        pager.load({ books(0, "a").copy(totalElements = 1, totalPages = 1) }) { it }
        assertTrue(pager.canSelectAll)
    }

    @Test
    fun aLateAppendCannotRestoreRowsRemovedByANewerRefresh() = runTest {
        val pager = SectionPager()
        pager.load({ books(0, "a", "b") }) { it }
        val release = CompletableDeferred<Unit>()
        pager.more()
        val old = launch(start = CoroutineStart.UNDISPATCHED) {
            pager.load({ release.await(); books(1, "c") }) { it }
        }
        pager.refresh()
        pager.load({ SectionPage(HomeSectionContent(), 0, 0, 0) }) { it }
        release.complete(Unit)
        old.join()
        assertTrue(pager.content.isEmpty)
        assertFalse(pager.hasMore)
        assertFalse(pager.loading)
    }

    @Test
    fun filteringOfflineProgressDoesNotLoseTheRemoteCursorOrAuthorizeStaleWrites() = runTest {
        val pager = SectionPager()
        pager.load({ books(0, "a", "b") }) { emptyList() }
        assertTrue(pager.content.isEmpty)
        assertTrue(pager.hasMore)
        pager.more()
        pager.load({ books(1, "c") }) { it.filter { row -> row.id == "c" } }
        assertEquals("c", pager.content.books.single().id)
        pager.refresh()
        pager.load({ throw IOException() }) { it.filter { row -> row.id == "a" } }
        assertEquals("a", pager.content.books.single().id)
        assertFalse(pager.canEdit)
    }
}
