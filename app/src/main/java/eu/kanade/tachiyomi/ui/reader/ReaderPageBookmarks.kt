package eu.kanade.tachiyomi.ui.reader

import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.BookmarkRepository

/** The dialog and toolbar share the database observation. Writes preserve the user's tap order. */
internal class ReaderPageBookmarks(
    private val repository: BookmarkRepository,
    private val writes: ReaderProgressWrites,
) {
    fun observe(chapterId: Long) = repository.observeBookmarksByChapter(chapterId)

    fun add(chapterId: Long, page: Int) = writes.submit { repository.addBookmark(chapterId, page) }

    fun remove(id: Long) = writes.submit { repository.removeBookmark(id) }

    fun toggle(chapterId: Long, page: Int) = writes.submit {
        if (repository.isPageBookmarked(chapterId, page)) {
            repository.removeBookmarkAtPage(chapterId, page)
        } else {
            repository.addBookmark(chapterId, page)
        }
    }
}


internal fun ReaderProgressWrites.submitChapterBookmark(
    chapterId: Long,
    bookmarked: Boolean,
    page: Long,
    save: suspend (ChapterUpdate) -> Unit,
) {
    val update = ChapterUpdate(
        id = chapterId,
        bookmark = bookmarked,
        bookmarkPage = if (bookmarked) page else 0L,
    )
    submit { save(update) }
}
