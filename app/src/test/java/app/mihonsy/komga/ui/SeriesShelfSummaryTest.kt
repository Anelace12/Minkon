package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.ReadProgressDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SeriesShelfSummaryTest {
    @Test
    fun bulkDownloadOnlyCountsNewAndRetryableVolumes() {
        assertEquals(false, canStartDownload(null))
        val states = app.mihonsy.komga.data.download.DownloadUiState.entries
        assertEquals(setOf("NONE", "ERROR"), states.filter(::canStartDownload).map { it.name }.toSet())
    }

    private val books = (1..32).map { n ->
        val progress = when (n) {
            1 -> ReadProgressDto(3, false, "2026-12-10T00:00:00Z")
            2 -> ReadProgressDto(64, true)
            3 -> ReadProgressDto(0, false)
            12 -> ReadProgressDto(27, false, "2026-12-11T00:00:00Z")
            else -> null
        }
        BookDto("b$n", "Volume $n", number = n, readProgress = progress)
    }

    @Test
    fun offlineFiltersUseTheDisplayedPagesWithoutDroppingOtherVolumesOrChangingOrder() {
        val all = books.reversed()
        val reading = all.byReadingStatus(ReadFilter.InProgress)
        assertEquals(listOf(12, 1), reading.map { it.number })
        assertEquals(1, seriesShelfSummary(reading).position)
        assertEquals(listOf(2), all.byReadingStatus(ReadFilter.Read).map { it.number })
        assertEquals(29, all.byReadingStatus(ReadFilter.Unread).size)
        assertEquals(emptyList<BookDto>(), reading.byReadingStatus(ReadFilter.Read))
        assertEquals(books.reversed(), all.byReadingStatus(ReadFilter.All))
    }

    @Test
    fun countsAndPositionIncludeBothPartiallyReadVolumes() {
        val shelf = seriesShelfSummary(books)
        assertEquals(SeriesShelfSummary(1, 2, 29, books[11], 12), shelf)
        assertEquals(32, shelf.total)
        assertEquals(12, shelf.targetIndex(hasHeader = true))
        assertEquals(11, shelf.targetIndex(hasHeader = false))
    }

    @Test
    fun locateUsesTheSortedFilteredPositionAndNotTheVolumeNumber() {
        val filtered = books.filter { it.readProgress?.completed == false && it.readProgress!!.page > 0 }
        val shelf = seriesShelfSummary(filtered.reversed())
        assertEquals(SeriesShelfSummary(0, 2, 0, books[11], 1), shelf)
        assertEquals(0, shelf.targetIndex(hasHeader = false))
        assertEquals(1, shelf.targetIndex(hasHeader = true))
    }

    @Test
    fun emptyAndCompletedResultsHaveNoTarget() {
        for (result in listOf(emptyList(), listOf(books[1]))) {
            val shelf = seriesShelfSummary(result)
            assertEquals(result.size, shelf.read)
            assertNull(shelf.target)
            assertNull(shelf.targetIndex(hasHeader = true))
        }
    }

    @Test
    fun locateWorksPastTheFirstPageOfALongSeries() {
        val prefix = (1..405).map { BookDto("prefix-$it", "Book $it") }
        val shelf = seriesShelfSummary(prefix + books)
        assertEquals(437, shelf.total)
        assertEquals(417, shelf.targetIndex(hasHeader = true))
        assertEquals(416, shelf.targetIndex(hasHeader = false))
    }
}
