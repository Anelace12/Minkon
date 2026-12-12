package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class SearchBatchesTest {
    private fun titles(ids: IntRange) = ids.map { SeriesDto("$it", "Series $it") }

    @Test
    fun everyMatchIsReachableAtBatchBoundaries() {
        for (count in listOf(0, 1, 99, 100, 101, 201, 601)) {
            val all = titles(1..count)
            var results = SearchBatches()
            var requests = 0
            while (true) {
                val page = results.nextPage ?: break
                check(requests++ < 8)
                results = results.append(PageableDto(all.drop(page * 100).take(100), count.toLong(), (count + 99) / 100, page, 100))
            }
            assertEquals(all, results.items)
            assertEquals(count.toLong(), results.total)
            assertEquals(maxOf(1, (count + 99) / 100), requests)
        }
    }

    @Test
    fun nextBatchUsesSameScopeAndFilters() = runBlocking {
        val client = mockk<KomgaApiClient>()
        every { client.readerScope } returns "nav"
        coEvery {
            client.getSeries(libraryId = "shelf", search = "series", tag = listOf("tag"), author = listOf("M,writer"), page = 1, size = 100)
        } returns PageableDto(titles(101..101), 101, 2, 1, 100)
        val first = SearchBatches().append(PageableDto(titles(1..100), 101, 2))
        val scope = KomgaSearchScope("nav", "shelf")
        val last = scope.find(client, " series ", listOf("tag"), listOf(AuthorDto("M", "writer")), checkNotNull(first.nextPage))
        assertEquals("101", first.append(last).items.last().id)
    }

    @Test
    fun finalPageOverlappingEarlierIdsDoesNotPretendTheMissingTitleWasLoaded() {
        val first = SearchBatches().append(PageableDto(titles(1..100), 200, 2))
        assertThrows(IOException::class.java) { first.append(PageableDto(titles(100..199), 200, 2, 1, 100)) }
        assertEquals(1, first.nextPage)
        assertEquals(200, first.append(PageableDto(titles(101..200), 200, 2, 1, 100)).items.size)
    }

    @Test
    fun repeatedOrEmptyBatchesDoNotLoopOrDestroyEarlierResults() {
        val first = SearchBatches().append(PageableDto(titles(1..2), 4, 2, size = 2))
        assertThrows(IOException::class.java) { first.append(PageableDto(emptyList(), 4, 2, 1, 2)) }
        assertThrows(IOException::class.java) { first.append(PageableDto(titles(1..2), 4, 2, 1, 2)) }
        assertEquals(1, first.nextPage)
        val retry = first.append(PageableDto(titles(2..4), 4, 2, 1, 2))
        assertEquals(titles(1..4), retry.items)
        assertEquals(null, retry.nextPage)
    }

    @Test
    fun aServerMayCapPageSizeOrOmitPageCount() {
        val first = SearchBatches().append(PageableDto(titles(1..2), totalElements = 3, size = 2))
        assertEquals(1, first.nextPage)
        val next = first.append(PageableDto(titles(3..3), totalElements = 3, number = 1))
        assertEquals(null, next.nextPage)
        assertEquals(3L, next.total)
    }
}
