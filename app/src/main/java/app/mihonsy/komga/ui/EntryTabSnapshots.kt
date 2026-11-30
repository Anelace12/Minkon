package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.Serializable

/** Construct a display-only projection; API DTOs also contain server paths, links and device names. */
@Serializable
internal data class HomeShelfSnapshot(val requestedAt: Long, val books: List<BookDto>, val series: List<SeriesDto>) {
    fun staleContent() = HomeSectionContent(
        books = books, series = series, requestedAt = requestedAt,
        localIds = books.mapTo(mutableSetOf()) { it.id },
    )

    companion object {
        fun from(content: HomeSectionContent, limit: Int) = HomeShelfSnapshot(
            content.requestedAt,
            content.books.take(limit).map { b ->
                BookDto(
                    id = b.id, name = snapshotLeaf(b.name), number = b.number,
                    seriesId = b.seriesId, seriesTitle = snapshotLabel(b.seriesTitle),
                    media = MediaDto(pagesCount = b.media.pagesCount),
                    metadata = BookMetadataDto(title = snapshotLabel(b.metadata.title), number = b.metadata.number),
                    readProgress = b.readProgress?.let { ReadProgressDto(it.page, it.completed, it.readDate) },
                )
            },
            content.series.take(limit).map(SeriesDto::forShelfSnapshot),
        )
    }
}

internal fun SeriesDto.forShelfSnapshot() = SeriesDto(
    id = id, name = snapshotLeaf(name),
    url = url?.let(::snapshotLeaf), booksCount = booksCount,
    booksReadCount = booksReadCount, booksInProgressCount = booksInProgressCount,
    booksUnreadCount = booksUnreadCount, metadata = SeriesMetadataDto(title = snapshotLabel(metadata.title)),
)

@Serializable
internal data class RecentBookSnapshot(val bookId: String, val title: String, val page: Int, val totalPages: Int, val readAt: Long)

@Serializable
internal data class RecentListSnapshot(
    val requestedAt: Long,
    val books: List<RecentBookSnapshot>,
    val offsetAwareTimestamps: Boolean = false,
)

private fun snapshotLeaf(value: String): String {
    val path = if (value.contains("://") || value.startsWith("file:", ignoreCase = true)) {
        runCatching { java.net.URI(value).rawPath }.getOrNull() ?: value.substringBefore('?').substringBefore('#')
    } else value
    return KomgaTitles.lastPathSegment(path).orEmpty()
}

internal fun snapshotLabel(value: String?): String? = value?.split(" · ")?.joinToString(" · ") { part ->
    if (part.startsWith("/") || part.startsWith("\\") || part.contains("://") ||
        part.startsWith("file:", ignoreCase = true) || (part.length >= 3 && part[1] == ':' && part[2] == '\\')
    ) snapshotLeaf(part) else part
}
