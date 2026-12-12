package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.sync.Position
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Never publish or persist a partial series in place of a complete snapshot. */
internal suspend fun fetchSeriesBookDirectory(
    client: KomgaApiClient,
    seriesId: String,
    sort: String,
    readStatus: String?,
    strictForWrite: Boolean = false,
): List<BookDto> {
    val requestedSize = 200
    val books = LinkedHashMap<String, BookDto>()
    var expected: Long? = null
    var expectedPages: Int? = null
    var page = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val response = client.getSeriesBooks(seriesId, page, requestedSize, readStatus, sort)
        if (response.totalElements > 0) {
            check(expected == null || expected == response.totalElements) { "Komga series changed during pagination" }
            expected = response.totalElements
        }
        if (strictForWrite) {
            // Older servers may omit the page number (decoded as zero) or the totals.
            // A positive page count must remain consistent until the final page.
            check(response.number == 0 || response.number == page)
            if (response.totalPages > 0) {
                check(expectedPages == null || expectedPages == response.totalPages)
                expectedPages = response.totalPages
            }
            if (expectedPages != null) {
                check(page < expectedPages && response.content.isNotEmpty())
                if (page + 1 < expectedPages && response.size > 0) check(response.content.size == response.size)
            }
        }
        if (response.content.isEmpty()) break
        for (book in response.content) {
            check(book.id.isNotBlank() && (book.seriesId == null || book.seriesId == seriesId))
            check(books.putIfAbsent(book.id, book) == null) { "Komga returned duplicate books during pagination" }
        }
        page++
        val more = when {
            expectedPages != null -> page < expectedPages
            response.totalPages > 0 -> page < response.totalPages
            expected != null -> books.size.toLong() < expected
            // A short page without totals can also be a server-imposed page size.
            strictForWrite -> true
            else -> response.content.size >= (response.size.takeIf { it > 0 } ?: requestedSize)
        }
        if (!more) break
    }
    check(expected == null || books.size.toLong() == expected) { "Incomplete Komga series directory" }
    return books.values.toList()
}

internal class EmptySeriesForListException : Exception()

/** Gather every selected series before issuing a single list mutation. An empty series,
 * a book in two different series or an interrupted page must not yield a partial addition. */
internal suspend fun KomgaApiClient.seriesBookIdsForList(seriesIds: List<String>): List<String> {
    val ids = linkedSetOf<String>()
    for (seriesId in seriesIds.distinct()) {
        check(
            seriesId.isNotBlank() && seriesId != "." && seriesId != ".." &&
                seriesId.none { it in "/\\?#%" || it.isISOControl() },
        )
        val books = fetchSeriesBookDirectory(this, seriesId, KOMGA_READER_SORT, readStatus = null, strictForWrite = true)
        val before = ids.size
        for (book in books) {
            if (!book.deleted) check(ids.add(book.id))
        }
        if (ids.size == before) throw EmptySeriesForListException()
    }
    if (ids.isEmpty()) throw EmptySeriesForListException()
    return ids.toList()
}

/** Cached chapters include removed books, and a migrated book can still have a legacy parent.
 * Resolve the current members with the same account as the eventual series command. */
internal suspend fun KomgaApiClient.seriesMarkTargets(seriesId: String, completed: Boolean): Map<String, Position> {
    check(seriesId.isNotBlank() && seriesId != "." && seriesId != ".." &&
        seriesId.none { it in "/\\?#%" || it.isISOControl() })
    val books = fetchSeriesBookDirectory(this, seriesId, KOMGA_READER_SORT, null, strictForWrite = true)
    return books.filterNot { it.deleted }.associate { book ->
        check(book.id != "." && book.id != ".." && book.id.none { it in "/\\?#%" || it.isISOControl() })
        bookUrl(book.id) to if (completed) Position(book.media.pagesCount.coerceAtLeast(1), true) else Position()
    }.also { check(it.isNotEmpty()) }
}
