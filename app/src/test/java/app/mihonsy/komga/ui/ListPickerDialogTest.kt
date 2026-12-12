package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KOMGA_READER_SORT
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.CollectionDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.ReadingListDto
import app.mihonsy.komga.data.seriesBookIdsForList
import eu.kanade.tachiyomi.R
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ListPickerDialogTest {
    private val client = mockk<KomgaApiClient>()
    private val list = ReadingListDto("r", "Reading")
    private val collection = CollectionDto("c", "Collection")
    private val books = (1..201).map { BookDto("b$it", "Book $it", number = it, seriesId = "s") }

    @Test
    fun aShelfRefreshCannotChangeTheSelectionOrItsOrderWhileChoosing() = runTest {
        val selected = mutableListOf("b2", "b1")
        val picker = ListPickerState(client, ListPickerAction.BooksToReadlist, selected)
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.addBooksToReadlist("r", listOf("b2", "b1"), "Reading") } returns Unit
        picker.reload()
        selected.clear()
        selected.add("b3")
        assertTrue(picker.submit(picker.choices.single(), ""))
        coVerify(exactly = 1) { client.addBooksToReadlist("r", listOf("b2", "b1"), "Reading") }
    }

    private fun seriesPicker(vararg ids: String) =
        ListPickerState(client, ListPickerAction.SeriesToReadlist, ids.toList())

    @Test
    fun createAndAppendUseTheSameCompleteSeriesOrderWithoutAnElementCount() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.take(200), totalPages = 2)
        coEvery { client.getSeriesBooks("s", 1, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.takeLast(1), totalPages = 2, number = 1)
        val extra = BookDto("extra", "Extra", seriesId = "t")
        coEvery { client.getSeriesBooks("t", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(listOf(extra.copy(id = "deleted", deleted = true), extra), totalElements = 2)
        val expected = books.map { it.id } + "extra"
        coEvery { client.addBooksToReadlist("r", expected, "Reading") } returns Unit
        coEvery { client.createReadlist("New", expected) } returns ReadingListDto("new", "New", expected)

        val adding = seriesPicker("s", "s", "t")
        adding.reload()
        assertTrue(adding.submit(adding.choices.single(), ""))
        val creating = seriesPicker("s", "t")
        creating.reload()
        assertTrue(creating.submit(null, " New "))
        coVerify(exactly = 1) { client.addBooksToReadlist("r", expected, "Reading") }
        coVerify(exactly = 1) { client.createReadlist("New", expected) }
        coVerify(exactly = 2) { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) }
    }

    @Test
    fun absenceOfBothTotalsRequiresAnEmptyFinalPageEvenIfTheServerCapsPageSize() = runTest {
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns PageableDto(books.take(2))
        coEvery { client.getSeriesBooks("s", 1, 200, null, KOMGA_READER_SORT) } returns PageableDto(books.drop(2).take(2))
        coEvery { client.getSeriesBooks("s", 2, 200, null, KOMGA_READER_SORT) } returns PageableDto(emptyList())
        assertEquals(books.take(4).map { it.id }, client.seriesBookIdsForList(listOf("s")))
    }

    @Test
    fun missingOverlappingUnrelatedAndInconsistentPagesNeverReachAMutation() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.take(200), totalPages = 2)
        for (last in listOf(
            PageableDto<BookDto>(emptyList()),
            PageableDto(books.drop(199)),
            PageableDto(books.takeLast(1), totalPages = 3),
            PageableDto(books.takeLast(1), totalElements = 202),
            PageableDto(books.takeLast(1), number = 2),
            PageableDto(listOf(books.last().copy(seriesId = "other"))),
        )) {
            coEvery { client.getSeriesBooks("s", 1, 200, null, KOMGA_READER_SORT) } returns last
            val action = seriesPicker("s")
            action.reload()
            assertFalse(action.submit(action.choices.single(), ""))
            assertEquals(R.string.list_picker_incomplete, action.failure)
        }
        coVerify(exactly = 0) { client.addBooksToReadlist(any(), any(), any()) }
    }

    @Test
    fun oneEmptySeriesPreventsPartialCreationAndTheReadingListStaysUntouched() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.take(1), totalElements = 1)
        coEvery { client.getSeriesBooks("empty", 0, 200, null, KOMGA_READER_SORT) } returns PageableDto(emptyList())
        val action = seriesPicker("s", "empty")
        action.reload()
        assertFalse(action.submit(null, "New"))
        assertEquals(R.string.list_picker_empty_series, action.failure)
        action.reload()
        assertFalse(action.submit(action.choices.single(), ""))
        coVerify(exactly = 0) { client.createReadlist(any(), any()) }
        coVerify(exactly = 0) { client.addBooksToReadlist(any(), any(), any()) }
    }

    @Test
    fun aFailedDirectoryCanBeReadAgainButReloadDoesNotResubmit() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.take(200), totalElements = 201)
        coEvery { client.getSeriesBooks("s", 1, 200, null, KOMGA_READER_SORT) } throws IOException("offline")
        val action = seriesPicker("s")
        action.reload()
        assertFalse(action.submit(action.choices.single(), ""))
        assertEquals(R.string.dashboard_server_unavailable, action.failure)
        action.reload()
        coVerify(exactly = 0) { client.addBooksToReadlist(any(), any(), any()) }

        coEvery { client.getSeriesBooks("s", 1, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.takeLast(1), totalElements = 201)
        coEvery { client.addBooksToReadlist("r", books.map { it.id }, "Reading") } returns Unit
        assertTrue(action.submit(action.choices.single(), ""))
        coVerify(exactly = 2) { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) }
        coVerify(exactly = 1) { client.addBooksToReadlist(any(), any(), any()) }
    }

    @Test
    fun cancellingWhileExpandingBlocksSecondClicksAndSendsNothing() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        val held = CompletableDeferred<PageableDto<BookDto>>()
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } coAnswers { held.await() }
        val action = seriesPicker("s")
        action.reload()
        val loading = async(start = CoroutineStart.UNDISPATCHED) { action.submit(null, "New") }
        assertEquals(ListPickerState.Step.Preparing, action.step)
        assertTrue(action.canDismiss)
        assertFalse(action.submit(action.choices.single(), ""))
        loading.cancelAndJoin()
        assertTrue(loading.isCancelled)
        coVerify(exactly = 0) { client.createReadlist(any(), any()) }
        coVerify(exactly = 0) { client.addBooksToReadlist(any(), any(), any()) }
    }

    @Test
    fun bothButtonsAreBlockedAcrossAllThreePickersUntilTheSingleWriteFinishes() = runTest {
        coEvery { client.getReadlists() } returns listOf(list)
        coEvery { client.getCollections() } returns listOf(collection)
        coEvery { client.getSeriesBooks("s", 0, 200, null, KOMGA_READER_SORT) } returns
            PageableDto(books.take(1), totalElements = 1)
        for (mode in ListPickerAction.entries) {
            val held = CompletableDeferred<Unit>()
            coEvery { client.addBooksToReadlist(any(), any(), any()) } coAnswers { held.await() }
            coEvery { client.addSeriesToCollection(any(), any(), any()) } coAnswers { held.await() }
            val action = ListPickerState(client, mode, listOf("s"))
            action.reload()
            val choice = action.choices.single()
            val writing = async(start = CoroutineStart.UNDISPATCHED) { action.submit(choice, "") }
            assertEquals(ListPickerState.Step.Writing, action.step)
            assertFalse(action.canDismiss)
            assertFalse(action.submit(null, "New"))
            assertFalse(action.submit(choice, ""))
            held.complete(Unit)
            assertTrue(writing.await())
            assertFalse(action.submit(choice, ""))
        }
        coVerify(exactly = 1) { client.addBooksToReadlist("r", listOf("s"), "Reading") }
        coVerify(exactly = 1) { client.addBooksToReadlist("r", listOf("b1"), "Reading") }
        coVerify(exactly = 1) { client.addSeriesToCollection("c", listOf("s"), "Collection") }
        coVerify(exactly = 0) { client.createCollection(any(), any()) }
        coVerify(exactly = 0) { client.createReadlist(any(), any()) }
    }

    @Test
    fun creatingAReadlistBlocksRepeatedCreateAndExistingChoices() = runTest {
        coEvery { client.getReadlists() } returns listOf(list, list.copy(id = "limited", name = "Limited", filtered = true))
        val held = CompletableDeferred<ReadingListDto>()
        coEvery { client.createReadlist("New", listOf("a")) } coAnswers { held.await() }
        val action = ListPickerState(client, ListPickerAction.BooksToReadlist, listOf("a"))
        action.reload()
        assertFalse(action.submit(action.choices.last(), "Limited"))
        val creating = async(start = CoroutineStart.UNDISPATCHED) { action.submit(null, "New") }
        assertFalse(action.canDismiss)
        assertFalse(action.submit(null, "New"))
        assertFalse(action.submit(action.choices.first(), ""))
        held.complete(ReadingListDto("new", "New", bookIds = listOf("a")))
        assertTrue(creating.await())
        coVerify(exactly = 1) { client.createReadlist("New", listOf("a")) }
        coVerify(exactly = 0) { client.addBooksToReadlist(any(), any(), any()) }
    }

    @Test
    fun lostCreateReplyRequiresAReloadAndCannotCreateTheSameListAgain() = runTest {
        coEvery { client.getCollections() } returns listOf(collection)
        coEvery { client.createCollection("New", listOf("s")) } throws IOException("lost reply")
        val action = ListPickerState(client, ListPickerAction.SeriesToCollection, listOf("s"))
        action.reload()
        assertFalse(action.submit(null, "New"))
        assertEquals(R.string.list_change_unknown, action.failure)
        assertTrue(action.canDismiss)
        assertFalse(action.submit(null, "New"))
        coEvery { client.getCollections() } returns listOf(CollectionDto("new", "New"))
        action.reload()
        assertFalse(action.canCreate(" New "))
        assertFalse(action.submit(null, "New"))
        assertFalse(action.submit(ListChoice("c", "Collection", false), ""))
        coVerify(exactly = 1) { client.createCollection(any(), any()) }
        coVerify(exactly = 0) { client.addSeriesToCollection(any(), any(), any()) }
    }
}
