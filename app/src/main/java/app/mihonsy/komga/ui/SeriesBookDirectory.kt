package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.sync.BookProgress
import java.time.Instant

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

/** An offline turn can make a different volume the latest one. Query only unsent, scoped URLs. */
internal suspend fun projectSeriesProgress(
    entries: List<BookDto>,
    bookUrl: (String) -> String,
    read: (String) -> BookProgress,
    pendingDates: suspend (List<String>) -> Map<String, Long>,
): List<BookDto> {
    val pending = mutableMapOf<Int, String>()
    val books = entries.mapIndexed { index, book ->
        val url = bookUrl(book.id)
        val saved = read(url)
        val local = saved.localPosition ?: return@mapIndexed book
        if (local.page <= 0 && !local.completed) return@mapIndexed book
        if (saved.pending != null) pending[index] = url
        val progress = book.readProgress ?: ReadProgressDto()
        book.copy(readProgress = progress.copy(page = local.page, completed = local.completed))
    }
    if (pending.isEmpty()) return books
    val dates = pendingDates(pending.values.toList())
    return books.toMutableList().apply {
        pending.forEach { (index, url) ->
            val time = dates[url]?.takeIf { it > 0 } ?: return@forEach
            val book = this[index]
            val progress = book.readProgress ?: return@forEach
            this[index] = book.copy(readProgress = progress.copy(readDate = Instant.ofEpochMilli(time).toString()))
        }
    }
}

private fun List<BookDto>.latestRead(): BookDto? {
    // Keep the server precision. Equal instants must not depend on the current grid order.
    return map { it to komgaReadInstant(it.readProgress?.readDate) }
        .maxWithOrNull(compareBy({ it.second }, { it.first.number }, { it.first.id }))?.first
}

/** A sort or a grid/list switch must not send the reader to the first visible cover. */
internal fun seriesResumeBook(books: List<BookDto>): BookDto? {
    val unfinished = books.filter { !it.deleted && it.readProgress?.completed != true }
    val inProgress = unfinished.filter { (it.readProgress?.page ?: 0) > 0 }
    if (inProgress.isNotEmpty()) {
        return inProgress.latestRead()
    }
    val ordered = unfinished.sortedBy { it.number ?: Int.MAX_VALUE }
    val last = books.filter { it.readProgress?.completed == true }
        .latestRead()?.number
    return last?.let { number -> ordered.firstOrNull { (it.number ?: Int.MIN_VALUE) > number } }
        ?: ordered.firstOrNull()
}
