package eu.kanade.tachiyomi.ui.reader.chapter

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.time.format.DateTimeFormatter

data class ReaderChapterItem(
    val chapter: Chapter,
    val manga: Manga,
    val isCurrent: Boolean,
    val visiblePage: Int?,
    val pageCount: Int,
    val dateFormat: DateTimeFormatter,
)


// Stored chapter progress is zero-based; Komga and the visible page are already one-based.
internal fun chapterProgressPage(visible: Int?, remote: Int?, storedIndex: Long, read: Boolean, total: Int): Int? {
    if (visible == null && remote == 0 && !read) return null
    val page = visible ?: remote?.takeIf { it > 0 } ?: when {
        read && total > 0 -> total
        storedIndex > 0 -> (storedIndex + 1).toInt()
        else -> return null
    }
    return if (total > 0) page.coerceIn(1, total) else page.coerceAtLeast(1)
}


data class ChapterDirectoryProgress(val position: Position, val pageCount: Int)

/** A catalogue response can precede a local write acknowledged while the request was in flight. */
internal fun chapterDirectoryPosition(remote: Position, beforeFetch: BookProgress?, current: BookProgress): Position =
    current.pending ?: current.sending ?: current.baseline?.takeIf { beforeFetch != null && current != beforeFetch } ?: remote
