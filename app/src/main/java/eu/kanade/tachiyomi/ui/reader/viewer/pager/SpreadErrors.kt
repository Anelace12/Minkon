package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.tachiyomi.ui.reader.model.ReaderPage

/** Both halves can fail independently. The overlay and its buttons always describe the latest remaining failure. */
internal class SpreadErrors {
    data class Failure(val page: ReaderPage, val cause: Throwable?)

    private val entries = linkedMapOf<ReaderPage, Failure>()
    val current: Failure? get() = entries.values.lastOrNull()

    fun record(page: ReaderPage, cause: Throwable?) {
        entries.remove(page)
        entries[page] = Failure(page, cause)
    }

    fun clear(page: ReaderPage) {
        entries.remove(page)
    }

    fun retry(action: (Failure) -> Unit) {
        current?.let(action)
    }
}
