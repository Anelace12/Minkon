package eu.kanade.tachiyomi.ui.reader.model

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
