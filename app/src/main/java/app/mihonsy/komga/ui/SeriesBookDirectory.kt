package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.sync.BookProgress
import java.time.Instant

internal suspend fun fetchSeriesBookDirectory(
    client: KomgaApiClient,
    seriesId: String,
    sort: String,
    readStatus: String?,
): List<BookDto> = app.mihonsy.komga.data.fetchSeriesBookDirectory(client, seriesId, sort, readStatus)

/** Keep the complete server response separate from the shelf's temporary local positions. */
internal data class SeriesDirectory(
    val series: SeriesDto,
    val remoteBooks: List<BookDto>,
    val books: List<BookDto>,
)

internal suspend fun refreshSeriesDirectory(
    client: KomgaApiClient,
    seriesId: String,
    sort: String,
    readStatus: String?,
    previous: SeriesDirectory?,
    project: suspend (List<BookDto>) -> List<BookDto>,
    publish: (SeriesDirectory) -> Unit,
) {
    // After returning from the reader, the next network call may hang or fail entirely.
    if (previous != null) {
        publish(previous.copy(books = project(previous.remoteBooks)))
    }
    val detail = client.getSeriesDetail(seriesId)
    val entries = fetchSeriesBookDirectory(client, seriesId, sort, readStatus)
    publish(SeriesDirectory(detail, entries, project(entries)))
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
