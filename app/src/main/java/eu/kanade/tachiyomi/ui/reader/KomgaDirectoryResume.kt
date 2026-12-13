package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** A user can leave a shelf or directory open while a second reader advances an unopened book.
 * Check in parallel with page loading. Real reading, even page one, needs the conflict UI. */
internal suspend fun ProgressJournal.unopenedDirectoryPosition(
    key: String,
    seriesUrl: String,
    hasHistory: Boolean,
    onVerifiedBook: (BookDto) -> Unit = {},
    clientForBook: () -> KomgaApiClient?,
): Position? {
    val id = key.substringAfterLast('/')
    if (id.isBlank() || !key.startsWith(KomgaSource.BOOK_URL_PREFIX)) return null
    return try {
        withTimeoutOrNull(1_000L) {
            withCatalogueRead(key.removeSuffix(id)) { request ->
                val before = read(key)
                if (before.localPosition != null || before.conflict != null || before.sending != null ||
                    (hasHistory && !before.catalogOnly)
                ) return@withCatalogueRead null
                val client = clientForBook() ?: return@withCatalogueRead null
                if (client.bookUrl(id) != key) return@withCatalogueRead null
                val book = client.getBook(id, cancelThroughBody = true)
                val sid = book.seriesId ?: return@withCatalogueRead null
                if (book.deleted || book.id != id || client.seriesUrl(sid) != seriesUrl) return@withCatalogueRead null
                val position = Position.from(book)
                if (position.page < 0 || book.media.pagesCount > 0 && position.page > book.media.pagesCount) {
                    return@withCatalogueRead null
                }
                // A verified zero also has to outlive an older shelf or paged directory.
                seedAll(mapOf(key to position), request, rememberUnread = true)
                onVerifiedBook(book)
                read(key).openingPosition ?: position
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A missing or slow server must not prevent opening an available local copy.
        null
    }
}

/** Apply after loading so preloaded chapters and newly fetched chapters use the same anchor. */
internal fun ReaderChapter.resumeFromDirectory(
    incognito: Boolean,
    catalogue: Position?,
    read: (String) -> BookProgress,
) {
    val key = chapter.url
    if (incognito || !key.startsWith(KomgaSource.BOOK_URL_PREFIX)) return
    val parts = key.removePrefix(KomgaSource.BOOK_URL_PREFIX).split('/')
    if (parts.size != 2 || parts.any { it.isBlank() }) return
    val pages = pages?.takeIf { it.isNotEmpty() } ?: return
    val entry = read(key)
    // A seeded chapter can still have the database default last_page_read = 0.
    // Never take the conflicting remote position until the reader chooses it.
    // The last verified single-book response or a manual mark may be newer than the
    // full directory, especially when that directory is reopened while offline.
    val position = entry.openingPosition ?: when {
        chapter.read -> Position(pages.size, completed = true)
        chapter.last_page_read > 0 -> Position(chapter.last_page_read + 1)
        else -> catalogue ?: entry.baseline
    } ?: return
    val target = if (position.completed) pages.lastIndex else position.page.coerceAtLeast(1) - 1
    val archive = pageLoader as? ArchivePageLoader
    if (archive != null) {
        try {
            archive.verifyResumePage(target, pages.size)
        } catch (failure: IOException) {
            if (pageLoader === archive) {
                pageLoader = null
                state = ReaderChapter.State.Error(failure)
                runCatching { archive.recycle() }
            }
            throw failure
        }
    }
    requestedPage = target.coerceIn(pages.indices)
}
