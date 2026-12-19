package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeSectionTest {
    @Test
    fun fullListsRequestTheNextPageWithTheOriginalSortAndFilter() = runBlocking {
        val client = mockk<KomgaApiClient>()
        val series = PageableDto(listOf(SeriesDto("201", "Series")), totalElements = 201, totalPages = 2, number = 1)
        val books = PageableDto(listOf(BookDto("201-1", "Book")), totalElements = 201, totalPages = 2, number = 1)
        coEvery { client.getUpdatedSeries(size = 200, page = 1) } returns series
        coEvery { client.getSeries(sort = "createdDate,desc", size = 200, page = 1) } returns series
        coEvery { client.getBooksOnDeck(size = 200, page = 1) } returns books
        coEvery { client.getBooks(sort = "createdDate,desc", size = 200, page = 1) } returns books
        coEvery { client.getBooks(sort = "readProgress.readDate,desc", readStatus = "READ", size = 200, page = 1) } returns books
        coEvery { client.getBooks(sort = "readProgress.readDate,desc", readStatus = "IN_PROGRESS", size = 200, page = 1) } returns books

        for (section in HomeSection.entries) {
            val page = section.loadPage(client, 200, 1)
            assertEquals(1, page.number)
            assertEquals(2, page.totalPages)
            assertEquals(201L, page.totalElements)
            if (section.isSeries) assertEquals(series.content, page.content.series)
            else assertEquals(books.content, page.content.books)
        }
    }

    @Test
    fun `resuming a book and starting the next volume use distinct server results`() = runBlocking {
        val client = mockk<KomgaApiClient>()
        val current = BookDto("current", "Current")
        val next = BookDto("next", "Next")
        coEvery {
            client.getBooks(readStatus = "IN_PROGRESS", sort = "readProgress.readDate,desc", size = 3)
        } returns PageableDto(content = listOf(current))
        coEvery { client.getBooksOnDeck(3) } returns PageableDto(content = listOf(next))

        assertEquals(listOf(current), HomeSection.ContinueReading.load(client, 3).books)
        assertEquals(listOf(next), HomeSection.OnDeck.load(client, 3).books)
    }
}
