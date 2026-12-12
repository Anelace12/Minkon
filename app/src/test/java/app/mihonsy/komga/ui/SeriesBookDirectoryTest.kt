package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.ReadProgressDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.io.IOException

class SeriesBookDirectoryTest {
    private val client = mockk<KomgaApiClient>()
    private val sort = "metadata.numberSort,desc"
    private val books = (205 downTo 1).map { BookDto("b$it", "Book $it", number = it) }

    @Test
    fun filteredDirectoryUsesTheSameSortOnEveryPageAndRetriesWithoutPublishingAPartialResult() {
        coEvery { client.getSeriesBooks("series", 0, 200, "UNREAD", sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        coEvery { client.getSeriesBooks("series", 1, 200, "UNREAD", sort) } throws IOException("temporary failure")

        assertThrows(IOException::class.java) {
            runBlocking { fetchSeriesBookDirectory(client, "series", sort, "UNREAD") }
        }
        coEvery { client.getSeriesBooks("series", 1, 200, "UNREAD", sort) } returns
            PageableDto(books.drop(200), totalElements = 205, totalPages = 2)
        val result = runBlocking { fetchSeriesBookDirectory(client, "series", sort, "UNREAD") }
        assertEquals(books, result)
        coVerify(exactly = 2) { client.getSeriesBooks("series", 0, 200, "UNREAD", sort) }
        coVerify(exactly = 2) { client.getSeriesBooks("series", 1, 200, "UNREAD", sort) }
    }

    @Test
    fun repeatedLastPageIsReportedInsteadOfReplacingACompleteSnapshot() {
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        coEvery { client.getSeriesBooks("series", 1, 200, null, sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { fetchSeriesBookDirectory(client, "series", sort, null) }
        }
    }

    @Test
    fun emptyPageTerminatesEvenWhenTheAdvertisedTotalIsStale() = runBlocking {
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(books.take(200), totalPages = 5)
        coEvery { client.getSeriesBooks("series", 1, 200, null, sort) } returns PageableDto(emptyList(), totalPages = 5)
        assertEquals(books.take(200), fetchSeriesBookDirectory(client, "series", sort, null))
        coVerify(exactly = 0) { client.getSeriesBooks("series", 2, 200, null, sort) }
    }

    @Test
    fun resumeUsesLastReadingDateRatherThanShelfSort() {
        val current = books[1].copy(readProgress = ReadProgressDto(6, false, "2026-12-11T08:00:00Z"))
        val older = books[2].copy(readProgress = ReadProgressDto(8, false, "2026-12-10T08:00:00Z"))
        val volumes = listOf(older, books[0], current)
        assertEquals(current, seriesResumeBook(volumes))
        assertEquals(current, seriesResumeBook(volumes.reversed()))
    }

    @Test
    fun nextVolumeFollowsTheLastFinishedNumberAndSkipsDeletedBooks() {
        val finished = books[2].copy(readProgress = ReadProgressDto(10, true))
        assertEquals(books[1], seriesResumeBook(listOf(books[0], books[1], finished, books[3])))
        assertEquals(books[0], seriesResumeBook(listOf(books[0], books[1].copy(deleted = true), finished)))
        assertEquals(books.last(), seriesResumeBook(books))
        assertEquals(null, seriesResumeBook(listOf(finished)))
        assertEquals(null, seriesResumeBook(emptyList()))
    }
}
