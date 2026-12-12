package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.source.KomgaSource
import kotlinx.serialization.json.JsonObject
import mihon.core.common.extensions.EMPTY
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.model.Manga

internal const val KOMGA_READER_SORT = "metadata.numberSort,asc"

// Mihon's ascending source sort compares sourceOrder in reverse. Negative one-based
// positions leave zero available for old rows and books opened without a directory.
private fun List<Chapter>.inKomgaSourceOrder(): List<Chapter> {
    val (ranked, unranked) = partition { it.sourceOrder != 0L }
    val ordered = ranked.sortedByDescending { it.sourceOrder }
    if (unranked.isEmpty()) return ordered

    // A server rank is a position, not a volume number. Merge older or individually
    // opened volumes into gaps by number, preserving every pair of known server ranks.
    val extras = unranked.sortedBy { it.chapterNumber.takeIf { n -> n > 0 } ?: Double.POSITIVE_INFINITY }
    return buildList(size) {
        var next = 0
        for (chapter in ordered) {
            while (next < extras.size && extras[next].chapterNumber > 0 &&
                extras[next].chapterNumber < chapter.chapterNumber
            ) {
                add(extras[next++])
            }
            add(chapter)
        }
        addAll(extras.subList(next, extras.size))
    }
}

internal fun List<Chapter>.inReaderOrder(manga: Manga): List<Chapter> =
    if (manga.source == KomgaSource.ID && manga.sorting == Manga.CHAPTER_SORTING_SOURCE) {
        inKomgaSourceOrder()
    } else {
        sortedWith(getChapterSort(manga, sortDescending = false))
    }

/** If a book disappeared during reading, keep just that open instance until the next
 * switch. Always start from the online list, never from a list containing an old exception. */
internal fun <T> List<T>.includingOpenBook(previous: List<T>, current: T, id: (T) -> Long?): List<T> {
    val currentId = id(current)
    val index = indexOfFirst { id(it) == currentId }
    if (index >= 0) {
        return if (this[index] === current) this else toMutableList().apply { set(index, current) }
    }
    val oldIndex = previous.indexOfFirst { id(it) == currentId }
    val preceding = previous.take(oldIndex.coerceAtLeast(0)).mapTo(hashSetOf(), id)
    val insertAt = indexOfLast { id(it) in preceding } + 1
    return toMutableList().apply { add(insertAt, current) }
}

internal data class KomgaChapterWrites(val inserts: List<Chapter>, val updates: List<ChapterUpdate>)

/** A single book can supply a number, but cannot determine or overwrite its series position. */
internal fun planKomgaChapters(
    mangaId: Long,
    books: List<BookDto>,
    existing: Map<String, Chapter>,
    bookUrl: (String) -> String,
    catalogAvailable: Boolean,
    fullDirectory: Boolean,
): KomgaChapterWrites {
    val inserts = mutableListOf<Chapter>()
    val updates = mutableListOf<ChapterUpdate>()
    books.forEachIndexed { index, book ->
        val url = bookUrl(book.id)
        val old = existing[url]
        val position = (index + 1).takeIf { fullDirectory }
        val order = position?.let { -it.toLong() }
        val number = (book.number?.takeIf { it > 0 } ?: position)?.toDouble()
        val names = KomgaNameCache.book(old?.memo ?: JsonObject.EMPTY, book, catalogAvailable)
        if (old == null) {
            inserts += Chapter.create().copy(
                mangaId = mangaId,
                url = url,
                name = book.name,
                sourceOrder = order ?: 0L,
                chapterNumber = number ?: -1.0,
                dateFetch = System.currentTimeMillis(),
                memo = names,
            )
        } else if (catalogAvailable) {
            val sourceOrder = order?.takeIf { it != old.sourceOrder }
            val chapterNumber = number?.takeIf { it != old.chapterNumber }
            val name = book.name.takeIf { it != old.name }
            val memo = names.takeIf { it != old.memo }
            if (sourceOrder != null || chapterNumber != null || name != null || memo != null) {
                updates += ChapterUpdate(
                    id = old.id, name = name, memo = memo, sourceOrder = sourceOrder, chapterNumber = chapterNumber,
                )
            }
        }
    }
    return KomgaChapterWrites(inserts, updates)
}
