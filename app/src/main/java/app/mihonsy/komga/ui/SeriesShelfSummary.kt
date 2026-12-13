package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto

/** Counts, resume target and position all refer to the same locally projected, sorted result. */
internal data class SeriesShelfSummary(
    val read: Int,
    val inProgress: Int,
    val unread: Int,
    val target: BookDto?,
    val position: Int?,
) {
    val total get() = read + inProgress + unread

    // Both the list and the grid count a full-width header as one lazy item.
    fun targetIndex(hasHeader: Boolean): Int? = position?.let { if (hasHeader) it else it - 1 }
}

internal fun seriesShelfSummary(books: List<BookDto>): SeriesShelfSummary {
    var read = 0
    var inProgress = 0
    for (book in books) {
        val progress = book.readProgress ?: continue
        when {
            progress.completed -> read++
            progress.page > 0 -> inProgress++
        }
    }
    val target = seriesResumeBook(books)
    return SeriesShelfSummary(
        read = read,
        inProgress = inProgress,
        unread = books.size - read - inProgress,
        target = target,
        position = target?.let { books.indexOf(it) + 1 },
    )
}

/** Filter the same progress the cover and resume action show, including unsent offline turns. */
internal fun List<BookDto>.byReadingStatus(filter: ReadFilter): List<BookDto> {
    if (filter == ReadFilter.All) return this
    return this.filter { book ->
        val progress = book.readProgress
        when {
            progress?.completed == true -> ReadFilter.Read
            (progress?.page ?: 0) > 0 -> ReadFilter.InProgress
            else -> ReadFilter.Unread
        } == filter
    }
}
