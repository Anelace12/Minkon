package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader

/** Both halves share one file. A missing file, its request and retries belong to that physical page. */
internal val ReaderPage.loadTarget: ReaderPage
    get() = if (this is InsertPage && chapter.pageLoader is KomgaPageLoader) parent else this

class InsertPage(val parent: ReaderPage) : ReaderPage(parent.index, parent.url, parent.imageUrl) {

    override var chapter: ReaderChapter = parent.chapter

    init {
        parent.hasSplitPage = true
        // Splitting already established that this image is wider than it is tall.
        // In a two-page layout it occupies the whole spread, even on the first draw.
        parent.fullPage = true
        status = State.Ready
        stream = parent.stream
    }
}
