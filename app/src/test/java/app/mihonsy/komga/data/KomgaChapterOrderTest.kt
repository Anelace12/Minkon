package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.source.KomgaSource
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.manga.model.Manga

class KomgaChapterOrderTest {
    private val manga = Manga.create().copy(id = 42, source = KomgaSource.ID)
    private val books = (1..32).map { BookDto("b$it", "Volume $it", number = it) }
    private fun scoped(id: String) = "komga://book/account-a/$id"
    private fun plan(
        entries: List<BookDto>,
        existing: List<Chapter> = emptyList(),
        fullDirectory: Boolean = true,
        online: Boolean = true,
    ) = planKomgaChapters(manga.id, entries, existing.associateBy { it.url }, ::scoped, online, fullDirectory)

    @Test
    fun sixthVolumeOpenedFirstGetsBothNeighborsWithoutChangingHistoryOrBookmark() {
        val old = plan(listOf(books[5]), fullDirectory = false).inserts.single()
            .copy(id = 501, lastPageRead = 31, bookmark = true, bookmarkPage = 12)
        val (inserted, updates) = plan(books, listOf(old))
        assertEquals(ChapterUpdate(id = 501, sourceOrder = -6), updates.single())
        val cached = listOf(old) + inserted
        val ordered = cached.inReaderOrder(manga)
        assertEquals(books.map { scoped(it.id) }, ordered.map { it.url })
        assertEquals(listOf("b5", "b6", "b7").map(::scoped), ordered.subList(4, 7).map { it.url })
        val refreshed = listOf(old.copy(sourceOrder = -6)) + inserted
        assertEquals(ordered.map { it.url }, refreshed.inReaderOrder(manga).map { it.url })
        assertTrue(plan(books, refreshed).updates.isEmpty())
    }

    @Test
    fun paginationRetainsServerOrderForMissingInvalidAndRepeatedNumbers() = runBlocking {
        val pageOne = (1..200).map { BookDto("b$it", "Volume $it", number = it) }
        val pageTwo = listOf(null, 0, -1, 210, 210).mapIndexed { i, number -> BookDto("extra$i", "Extra", number) }
        val client = mockk<KomgaApiClient>()
        coEvery { client.getSeriesBooks("s", 0, 200, null, "metadata.numberSort,asc") } returns
            PageableDto(pageOne, totalElements = 205, totalPages = 2)
        coEvery { client.getSeriesBooks("s", 1, 200, null, "metadata.numberSort,asc") } returns
            PageableDto(pageTwo, totalElements = 205, totalPages = 2)
        val directory = fetchSeriesBookDirectory(client, "s", KOMGA_READER_SORT, readStatus = null)
        val ordered = plan(directory).inserts.reversed().inReaderOrder(manga)
        assertEquals((pageOne + pageTwo).map { scoped(it.id) }, ordered.map { it.url })
        assertEquals(listOf(201.0, 202.0, 203.0, 210.0, 210.0), ordered.takeLast(5).map { it.chapterNumber })
        val last = ordered.last()
        assertTrue(plan(listOf(pageTwo.last()), listOf(last), fullDirectory = false).updates.isEmpty())
    }

    @Test
    fun offlineSingleBooksAndLegacyRowsUseNumbersWithoutRelyingOnInsertOrder() {
        val cached = listOf(6, 1, 2, 7, 5).map {
            plan(listOf(books[it - 1]), fullDirectory = false, online = false).inserts.single()
        }
        assertEquals(listOf(1, 2, 5, 6, 7), cached.inReaderOrder(manga).map { it.chapterNumber.toInt() })
        assertEquals(cached, cached.inReaderOrder(manga.copy(source = 7)))
        val explicit = manga.copy(chapterFlags = Manga.CHAPTER_SORTING_NUMBER)
        val custom = cached.mapIndexed { index, it -> it.copy(sourceOrder = -index - 1L) }
        assertEquals(custom, custom.inReaderOrder(manga))
        assertEquals(listOf(1, 2, 5, 6, 7), custom.inReaderOrder(explicit).map { it.chapterNumber.toInt() })
    }

    @Test
    fun mixedOfflineCacheMergesLegacyNumbersIntoGapsWithoutChangingKnownServerOrder() {
        val ordered = plan(listOf(books[0], books[5], books[6])).inserts
        val older = plan(listOf(books[4], books[1]), fullDirectory = false).inserts
        val unknown = older.last().copy(url = scoped("unknown"), chapterNumber = -1.0)
        val cached = ordered.reversed() + older + unknown
        assertEquals(listOf(1, 2, 5, 6, 7, -1), cached.inReaderOrder(manga).map { it.chapterNumber.toInt() })
        val custom = plan(listOf(books[6], books[0], books[5])).inserts
        assertEquals(custom, (custom + older).inReaderOrder(manga).filter { it.sourceOrder != 0L })
    }

    @Test
    fun removedBookIsOnlyKeptWhileActuallyOpenAndNeverBecomesTheNextBook() {
        val cached = plan(books.take(3)).inserts.mapIndexed { i, chapter -> chapter.copy(id = i + 1L) }
        val online = listOf(cached.first(), cached.last())
        val arrivedBeforeSwitch = online.includingOpenBook(cached, cached.first()) { it.id }
        assertEquals(listOf(1L, 3L), arrivedBeforeSwitch.map { it.id })
        val active = cached[1].copy(lastPageRead = 37, bookmark = true)
        val arrivedAfterSwitch = online.includingOpenBook(cached, active) { it.id }
        assertEquals(listOf(1L, 2L, 3L), arrivedAfterSwitch.map { it.id })
        assertSame(active, arrivedAfterSwitch[1])
        val afterLeaving = online.includingOpenBook(arrivedAfterSwitch, cached.last()) { it.id }
        assertEquals(listOf(1L, 3L), afterLeaving.map { it.id })
        assertEquals(3, cached.size)
    }

    @Test
    fun latestOpenInstanceWinsOverFetchedCopyAndSurvivesAnEmptyOnlineDirectory() {
        val cached = plan(books.take(3)).inserts.mapIndexed { i, chapter -> chapter.copy(id = i + 1L) }
        val active = cached.last().copy(lastPageRead = 37)
        assertSame(active, cached.includingOpenBook(cached, active) { it.id }.last())
        assertSame(active, emptyList<Chapter>().includingOpenBook(cached, active) { it.id }.single())
    }

    @Test
    fun correctionTouchesOnlyMatchingScopedChapterAndPreservesOtherFields() {
        val book = books[5]
        val old = plan(listOf(book), fullDirectory = false).inserts.single().copy(id = 71, chapterNumber = 1.0)
        val foreign = old.copy(id = 72, url = "komga://book/account-b/b6")
        val result = plan(listOf(book), listOf(foreign, old))
        assertEquals(ChapterUpdate(id = 71, chapterNumber = 6.0, sourceOrder = -1), result.updates.single())
        val onlyForeign = plan(listOf(book), listOf(foreign))
        assertTrue(onlyForeign.updates.isEmpty())
        assertEquals(scoped(book.id), onlyForeign.inserts.single().url)
    }
}
