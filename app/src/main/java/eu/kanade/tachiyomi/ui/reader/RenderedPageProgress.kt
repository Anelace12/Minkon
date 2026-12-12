package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import java.util.WeakHashMap

/** A failed or superseded toolbar request must never seek within the chapter left on screen. */
internal fun firstPageAfterSwitch(
    previous: ReaderChapter?,
    loaded: ReaderChapter?,
    current: ReaderChapter?,
): ReaderPage? = loaded?.takeIf { it !== previous && it === current }?.pages?.firstOrNull()

internal fun restoredPageIndex(saved: LongArray?, chapterId: Long?, incognito: Boolean): Int? {
    if (incognito || saved == null || saved.size != 2 || saved[0] != chapterId) return null
    return saved[1].toInt().takeIf { it >= 0 }
}

/** Selection and decoding can arrive in either order. Only the visible, decoded spread counts. */
internal class RenderedPageProgress {
    private val rendered = WeakHashMap<ReaderPage, Int>()
    private var selected: ReaderPage? = null
    private var selectedSecond: ReaderPage? = null
    private var lastPage: ReaderPage? = null
    private var lastPosition: Position? = null
    private var jump: Pair<ReaderPage, BookProgress>? = null

    /** The journal stays untouched until a matching visible image reaches the write queue. */
    fun requestServer(target: ReaderPage, expected: BookProgress): ReaderPage? {
        jump = target to expected
        return selected?.takeIf { displays(it, target) }
    }

    fun cancelServer() {
        jump = null
    }

    fun confirmServer(page: ReaderPage): BookProgress? {
        val (target, expected) = jump ?: return null
        if (!displays(page, target)) return null
        jump = null
        return expected
    }

    private fun displays(page: ReaderPage, target: ReaderPage): Boolean =
        visiblePosition(page) != null && (page === target || displayedSecond(page) === target)

    fun displayedSecond(page: ReaderPage): ReaderPage? =
        selectedSecond?.takeIf { page === selected && rendered[page] == it.index && it.chapter === page.chapter }

    fun select(page: ReaderPage, second: ReaderPage?): Position? {
        val target = jump?.first
        if (target !== page && target !== second) cancelServer()
        selected = page
        selectedSecond = second
        return progress(page)
    }

    fun invalidate(page: ReaderPage) {
        rendered.remove(page)
        if (lastPage === page) lastPage = null
    }

    fun deselect() {
        cancelServer()
        selected = null
        selectedSecond = null
        lastPage = null
    }

    fun render(page: ReaderPage, second: ReaderPage?): Position? {
        // Keep values free of ReaderPage references so a recycled chapter can be collected.
        rendered[page] = second?.takeIf { it.chapter === page.chapter && it.index == page.index + 1 }?.index
            ?: page.index
        return progress(page)
    }

    fun visiblePosition(page: ReaderPage): Position? {
        if (page !== selected) return null
        val end = rendered[page] ?: return null
        val pages = page.chapter.pages ?: return null
        if (end != page.index && pages.getOrNull(end) !== selectedSecond) return null
        val completed = end == pages.lastIndex
        // Keep the first page as the resume anchor except when the spread finishes the book.
        return Position(if (completed) pages.size else page.index + 1, completed)
    }

    private fun progress(page: ReaderPage): Position? {
        val position = visiblePosition(page) ?: return null
        val target = jump?.first
        if (target != null) {
            // The temporary first half of a spread must not replace the previous local page.
            if (!displays(page, target)) return null
        } else if (lastPage === page && lastPosition == position) return null
        lastPage = page
        lastPosition = position
        return position
    }
}
