package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter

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
    val position = entry.localPosition ?: when {
        entry.catalogOnly -> catalogue ?: entry.baseline
        chapter.read -> Position(pages.size, completed = true)
        chapter.last_page_read > 0 -> Position(chapter.last_page_read + 1)
        else -> catalogue ?: entry.baseline
    } ?: return
    requestedPage = if (position.completed) pages.lastIndex else (position.page.coerceAtLeast(1) - 1).coerceIn(pages.indices)
    (pageLoader as? KomgaPageLoader)?.select(requestedPage)
}
