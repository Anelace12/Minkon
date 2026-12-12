package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.KomgaListChangedException
import app.mihonsy.komga.data.KomgaListPreflightException
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.CollectionDto
import app.mihonsy.komga.data.model.ReadingListDto
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ListDetailsTest {
    private val client = mockk<KomgaApiClient>()
    private val collection = CollectionDto("c", "Collection", seriesIds = listOf("3", "2", "1"))
    private val readlist = ReadingListDto("r", "List", bookIds = listOf("2", "1"))
    private val books = listOf(BookDto("1", "One"), BookDto("2", "Two"))

    @Test
    fun retryReloadsCollectionMembershipAndAllSeriesInOrder() = runTest {
        val state = ListDetailState<SeriesDto>()
        coEvery { client.getCollection("c") } throws IOException("private address")
        state.load { client.collectionDetails("c") }
        assertEquals(R.string.dashboard_server_unavailable, state.details?.failure)
        state.refresh()
        state.refresh()
        assertEquals(1, state.revision)
        coEvery { client.getCollection("c") } returns collection
        coEvery { client.getSeriesDetail(any()) } answers { SeriesDto(firstArg(), "Series") }
        coEvery { client.getSeriesDetail("2") } throws KomgaException("private response", 503)
        state.load { client.collectionDetails("c") }
        assertEquals(listOf("3", "1"), state.details?.items?.map { it.id })
        assertEquals(R.string.collection_partial, state.details?.failure)
        assertFalse(state.editable)
        assertNull(state.details?.expectedMembers)
        assertFalse(state.remove(requireNotNull(state.details).items.first()) { error("Partial write") })
        state.refresh()
        coEvery { client.getCollection("c") } returns collection.copy(name = "Renamed", seriesIds = listOf("2", "3"))
        coEvery { client.getSeriesDetail("2") } returns SeriesDto("2", "Recovered")
        state.load { client.collectionDetails("c") }
        assertEquals("Renamed", state.details?.title)
        assertEquals(listOf("2", "3"), state.details?.items?.map { it.id })
        assertEquals(listOf("2", "3"), state.details?.expectedMembers)
        assertNull(state.details?.failure)
        assertTrue(state.editable)
        coVerify(exactly = 3) { client.getCollection("c") }
        coVerify(exactly = 2) { client.getSeriesDetail("3") }
    }

    @Test
    fun allSeriesFailingIsDistinctFromAnEmptyCollection() = runTest {
        coEvery { client.getCollection("c") } returns collection
        coEvery { client.getSeriesDetail(any()) } returns SeriesDto("other", "Wrong item")
        val failed = client.collectionDetails("c")
        assertTrue(failed.items.isEmpty())
        assertFalse(failed.editable)
        assertEquals(R.string.load_failed_short, failed.failure)
        coEvery { client.getCollection("c") } returns collection.copy(seriesIds = emptyList())
        val empty = client.collectionDetails("c")
        assertTrue(empty.items.isEmpty())
        assertNull(empty.failure)
    }

    @Test
    fun retryAfterBooksFailureGetsFreshListNameAndOrder() = runTest {
        val state = ListDetailState<BookDto>()
        coEvery { client.getReadlist("r") } returns readlist
        coEvery { client.getReadlistBooks("r") } throws IOException("private response")
        state.load { client.readlistDetails("r") }
        assertFalse(state.editable)
        assertEquals(R.string.dashboard_server_unavailable, state.details?.failure)
        state.refresh()
        coEvery { client.getReadlist("r") } returns readlist.copy(name = "Updated")
        coEvery { client.getReadlistBooks("r") } returns books
        state.load { client.readlistDetails("r") }
        assertEquals("Updated", state.details?.title)
        assertEquals(books.reversed(), state.details?.items)
        assertTrue(state.editable)
        coVerify(exactly = 2) { client.getReadlist("r") }
        coVerify(exactly = 2) { client.getReadlistBooks("r") }
    }

    @Test
    fun filteredAndLegacyListsAreReadableWithoutAllowingReplaceAllWrites() = runTest {
        coEvery { client.getReadlistBooks("r") } returns books
        for (list in listOf(
            readlist.copy(filtered = true),
            readlist.copy(bookIds = emptyList()),
            readlist.copy(bookIds = listOf("2")),
        )) {
            coEvery { client.getReadlist("r") } returns list
            val state = ListDetailState<BookDto>()
            state.load { client.readlistDetails("r") }
            assertEquals(books, state.details?.items)
            assertNull(state.details?.failure)
            assertNull(state.details?.expectedMembers)
            assertFalse(state.remove(books.first()) { error("Unexpected write") })
            assertNull(state.details?.failure)
        }
    }

    @Test
    fun removalUsesMetadataOrderAndOnlyDropsTheAcknowledgedMember() = runTest {
        coEvery { client.getReadlist("r") } returns readlist
        coEvery { client.getReadlistBooks("r") } returns books
        val state = ListDetailState<BookDto>()
        state.load { client.readlistDetails("r") }
        val snapshots = mutableListOf<List<String>>()
        assertTrue(state.remove(books.last()) { snapshots.add(it) })
        assertFalse(state.remove(books.last()) { error("Repeated write") })
        assertTrue(state.remove(books.first()) { snapshots.add(it) })
        assertEquals(listOf(listOf("2", "1"), listOf("1")), snapshots)
        assertTrue(requireNotNull(state.details).items.isEmpty())
        assertEquals(emptyList<String>(), state.details?.expectedMembers)
    }

    @Test
    fun filteredOrDuplicatedCollectionsNeverSendTheVisibleSubset() = runTest {
        coEvery { client.getSeriesDetail(any()) } answers { SeriesDto(firstArg(), "Series") }
        for (item in listOf(
            collection.copy(filtered = true),
            collection.copy(seriesIds = listOf("2", "2")),
        )) {
            coEvery { client.getCollection("c") } returns item
            val state = ListDetailState<SeriesDto>()
            state.load { client.collectionDetails("c") }
            assertNull(state.details?.expectedMembers)
            assertFalse(state.remove(requireNotNull(state.details).items.first()) { error("Unexpected write") })
        }
    }

    @Test
    fun staleMembershipAndLostRemoveReplyBothRequireAReadBeforeAnotherEdit() = runTest {
        for ((failure, message) in listOf(
            KomgaListChangedException() to R.string.list_update_blocked,
            KomgaException("private response", 409) to R.string.list_change_rejected,
            KomgaListPreflightException(IOException("private response")) to R.string.dashboard_server_unavailable,
            KomgaListPreflightException(KomgaException("private response", 403)) to R.string.dashboard_connection_invalid,
            KomgaException("private response", 503) to R.string.list_remove_unconfirmed,
            KomgaException("private response", 504) to R.string.list_remove_unconfirmed,
            IOException("private details") to R.string.list_remove_unconfirmed,
        )) {
            val state = ListDetailState<BookDto>()
            state.load { ListDetails("List", books, expectedMembers = books.map { it.id }) }
            var attempts = 0
            assertFalse(state.remove(books.first()) { attempts++; throw failure })
            assertFalse(state.remove(books.first()) { attempts++ })
            assertEquals(1, attempts)
            assertEquals(message, state.details?.failure)
            assertEquals(books, state.details?.items)
            assertNull(state.details?.expectedMembers)
            state.refresh()
            state.load { ListDetails("List", books.drop(1), expectedMembers = listOf("2")) }
            assertTrue(state.editable)
            assertFalse(state.remove(books.first()) { attempts++ })
            assertEquals(1, attempts)
        }
    }

    @Test
    fun wrongParentCannotResolveOrEditAnotherListsMembers() = runTest {
        coEvery { client.getCollection("c") } returns collection.copy(id = "other")
        coEvery { client.getReadlist("r") } returns readlist.copy(id = "other")
        val series = ListDetailState<SeriesDto>()
        val volumes = ListDetailState<BookDto>()
        series.load { client.collectionDetails("c") }
        volumes.load { client.readlistDetails("r") }
        assertFalse(series.editable)
        assertFalse(volumes.editable)
        assertEquals(R.string.load_failed_short, series.details?.failure)
        assertEquals(R.string.load_failed_short, volumes.details?.failure)
        coVerify(exactly = 0) { client.getSeriesDetail(any()) }
        coVerify(exactly = 0) { client.getReadlistBooks(any()) }
    }

    @Test
    fun cancellationStopsSeriesLookupWithoutPublishingPartialContent() = runTest {
        val cancelled = CancellationException("Left screen")
        coEvery { client.getCollection("c") } returns collection
        coEvery { client.getSeriesDetail("3") } returns SeriesDto("3", "First")
        coEvery { client.getSeriesDetail("2") } throws cancelled
        val state = ListDetailState<SeriesDto>()
        val error = runCatching { state.load { client.collectionDetails("c") } }.exceptionOrNull()
        assertSame(cancelled, error)
        assertNull(state.details)
        coVerify(exactly = 0) { client.getSeriesDetail("1") }
    }
}
