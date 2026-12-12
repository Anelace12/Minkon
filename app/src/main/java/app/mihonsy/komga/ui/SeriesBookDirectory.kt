package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto

/** Assemble a complete ordered result before the view replaces its last successful snapshot. */
internal suspend fun fetchSeriesBookDirectory(
    client: KomgaApiClient,
    seriesId: String,
    sort: String,
    readStatus: String?,
): List<BookDto> {
    val requestedSize = 200
    val books = LinkedHashMap<String, BookDto>()
    var page = 0
    while (true) {
        val response = client.getSeriesBooks(seriesId, page, requestedSize, readStatus, sort)
        if (response.content.isEmpty()) break
        val previousSize = books.size
        response.content.forEach { books.putIfAbsent(it.id, it) }
        check(books.size > previousSize) { "Komga returned the same book page twice" }
        page++
        val more = when {
            response.totalPages > 0 -> page < response.totalPages
            response.totalElements > 0 -> books.size.toLong() < response.totalElements
            else -> response.content.size >= (response.size.takeIf { it > 0 } ?: requestedSize)
        }
        if (!more) break
    }
    return books.values.toList()
}

/** A sort or a grid/list switch must not send the reader to the first visible cover. */
internal fun seriesResumeBook(books: List<BookDto>): BookDto? {
    val unfinished = books.filter { !it.deleted && it.readProgress?.completed != true }
    val inProgress = unfinished.filter { (it.readProgress?.page ?: 0) > 0 }
    if (inProgress.isNotEmpty()) {
        return inProgress.maxByOrNull { parseKomgaReadDate(it.readProgress?.readDate) }
    }
    val ordered = unfinished.sortedBy { it.number ?: Int.MAX_VALUE }
    val last = books.filter { it.readProgress?.completed == true }
        .maxByOrNull { parseKomgaReadDate(it.readProgress?.readDate) }?.number
    return last?.let { number -> ordered.firstOrNull { (it.number ?: Int.MIN_VALUE) > number } }
        ?: ordered.firstOrNull()
}
