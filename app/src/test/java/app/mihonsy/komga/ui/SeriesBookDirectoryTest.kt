package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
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
    fun offlineReturnShowsLastRenderedPageEvenWhenTheSeriesRequestFails() {
        val remote = books.first().copy(readProgress = ReadProgressDto(8, false))
        val original = listOf(remote)
        val cached = SeriesDirectory(SeriesDto("series", "Title"), original, original)
        val displayed = mutableListOf<SeriesDirectory>()
        coEvery { client.getSeriesDetail("series") } coAnswers {
            assertEquals(10, displayed.single().books.single().readProgress?.page)
            throw IOException("503")
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                refreshSeriesDirectory(
                    client, "series", sort, null, cached,
                    project = { rows ->
                        projectSeriesProgress(rows, { "account/$it" }, {
                            BookProgress(baseline = Position(8), pending = Position(10))
                        }) { emptyMap() }
                    },
                    publish = { displayed.add(it) },
                )
            }
        }
        val result = displayed.single()
        assertEquals(10, seriesShelfSummary(result.books).target?.readProgress?.page)
        assertEquals(8, result.remoteBooks.single().readProgress?.page)
        assertEquals(8, cached.books.single().readProgress?.page)
    }

    @Test
    fun retryStartsFromOriginalRowsAndOnlyReplacesThemAfterACompleteResponse() = runBlocking {
        val raw = listOf(books[0].copy(readProgress = ReadProgressDto(8, false)))
        val previous = SeriesDirectory(
            SeriesDto("series", "Old"), raw,
            listOf(books[0].copy(readProgress = ReadProgressDto(10, false))),
        )
        val results = mutableListOf<SeriesDirectory>()
        val fresh = listOf(books[1], books[0])
        coEvery { client.getSeriesDetail("series") } returns SeriesDto("series", "New")
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(fresh, totalElements = 2, totalPages = 1)
        refreshSeriesDirectory(
            client, "series", sort, null, previous,
            project = { rows -> rows },
            publish = { results.add(it) },
        )
        assertEquals(listOf("Old", "New"), results.map { it.series.name })
        assertEquals(raw, results.first().books)
        assertEquals(fresh, results.last().books)
    }

    @Test
    fun failedFirstLoadDoesNotPublishAnEmptyOrPartialDirectory() {
        coEvery { client.getSeriesDetail("series") } returns SeriesDto("series", "New")
        coEvery { client.getSeriesBooks("series", 0, 200, "UNREAD", sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        coEvery { client.getSeriesBooks("series", 1, 200, "UNREAD", sort) } throws IOException("503")
        assertThrows(IOException::class.java) {
            runBlocking {
                refreshSeriesDirectory(
                    client, "series", sort, "UNREAD", null,
                    project = { error("No complete input") },
                    publish = { error("No previous directory") },
                )
            }
        }
    }

    @Test
    fun recentOfflineVolumeUsesScopedLocalTimeAndPositionsWithoutWritingAnythingBack() = runBlocking {
        val older = books[0].copy(readProgress = ReadProgressDto(5, false, "2026-05-02T12:00:00Z"))
        val offline = books[1]
        val entries = listOf(older, offline)
        val scoped = "komga://book/this-account/"
        val projected = projectSeriesProgress(entries, { scoped + it }, { url ->
            if (url == scoped + offline.id) BookProgress(pending = Position(17))
            else BookProgress(baseline = Position(8))
        }) { urls ->
            assertEquals(listOf(scoped + offline.id), urls)
            mapOf(urls.single() to java.time.Instant.parse("2026-05-02T12:01:00Z").toEpochMilli())
        }
        assertEquals(offline.id, seriesResumeBook(projected)?.id)
        assertEquals(17, projected.last().readProgress?.page)
        assertEquals(8, projected.first().readProgress?.page)
        assertEquals(null, offline.readProgress)
        assertEquals(5, older.readProgress?.page)
        assertEquals(entries, projectSeriesProgress(entries, { scoped + it }, { BookProgress() }) {
            error("Do not query history for a clean series")
        })
    }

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
    fun positiveTotalRejectsEmptyOverlappingOrTruncatedFinalPageBeforeReplacingTheCache() {
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        for (last in listOf(emptyList(), books.drop(199).take(5), books.drop(201))) {
            coEvery { client.getSeriesBooks("series", 1, 200, null, sort) } returns
                PageableDto(last, totalPages = 2)
            assertThrows(IllegalStateException::class.java) {
                runBlocking { fetchSeriesBookDirectory(client, "series", sort, null) }
            }
        }
    }

    @Test
    fun overlappingPagesWithoutATotalStillRejectAnUnstableDirectory() {
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(books.take(200), totalPages = 2)
        coEvery { client.getSeriesBooks("series", 1, 200, null, sort) } returns
            PageableDto(books.drop(199).take(5), totalPages = 2)
        assertThrows(IllegalStateException::class.java) {
            runBlocking { fetchSeriesBookDirectory(client, "series", sort, null) }
        }
    }

    @Test
    fun changingTotalRequiresANewDirectoryRequest() {
        coEvery { client.getSeriesBooks("series", 0, 200, null, sort) } returns
            PageableDto(books.take(200), totalElements = 205, totalPages = 2)
        coEvery { client.getSeriesBooks("series", 1, 200, null, sort) } returns
            PageableDto(books.drop(201), totalElements = 204, totalPages = 2)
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
    fun resumeRespectsSubMillisecondOrderAndIsStableForTies() {
        // The long-title fixture creates both records within the same millisecond.
        val first = BookDto("1-1", "Volume 1", number = 1, readProgress = ReadProgressDto(3, false, "2026-12-12T15:57:35.553548Z"))
        val latest = BookDto("1-12", "Volume 12", number = 12, readProgress = ReadProgressDto(31, false, "2026-12-12T23:57:35.553551+08:00"))
        assertEquals(latest, seriesResumeBook(listOf(first, latest)))
        assertEquals(latest, seriesResumeBook(listOf(latest, first)))
        val tied = first.copy(readProgress = latest.readProgress)
        assertEquals(seriesResumeBook(listOf(tied, latest)), seriesResumeBook(listOf(latest, tied)))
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
