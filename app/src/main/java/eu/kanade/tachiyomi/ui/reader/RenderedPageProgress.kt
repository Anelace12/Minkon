package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.forServerPageCount
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import java.util.WeakHashMap

/** A split has two independent holders but only one page in the book and the journal. */
internal val ReaderPage.physicalPage: ReaderPage
    get() = (this as? InsertPage)?.parent ?: this

/** A failed or superseded toolbar request must never seek within the chapter left on screen. */
internal fun firstPageAfterSwitch(
    previous: ReaderChapter?,
    loaded: ReaderChapter?,
    current: ReaderChapter?,
): ReaderPage? = loaded?.takeIf { it !== previous && it === current }?.pages?.firstOrNull()

internal fun restoredPageIndex(
    saved: LongArray?,
    chapterId: Long?,
    incognito: Boolean,
    opening: () -> Position? = { null },
): Int? {
    if (incognito || saved == null || saved.size !in 2..3 || saved[0] != chapterId) return null
    // A shorter copy may have clamped the last spread to its own end. The journal
    // refused that substitute. Do not replay it as a real turn after process death.
    val end = saved.getOrNull(2) ?: 0L
    if (end > 0) {
        val anchor = opening()
        if (anchor != null && !anchor.completed && anchor.page > end) return anchor.page - 1
    }
    return saved[1].toInt().takeIf { it >= 0 }
}

/** Only preserve a known anchor. A preview cannot advance the journal to an unseen page. */
internal fun Position.preservingAnchor(secondNumber: Int?, previous: BookProgress?, pageCount: Int = 0): Position? {
    if (completed || secondNumber == null || secondNumber != page + 1) return this
    // A clamped final spread can draw its first half before the last image arrives.
    // Saving that preview would erase the longer edition's anchor before komgaFinish.
    val opening = previous?.openingPosition
    if (secondNumber == pageCount && opening != null && !opening.completed && opening.page > pageCount) return null
    val anchor = previous?.pending ?: previous?.baseline
    return anchor?.takeIf { !it.completed && it.page == secondNumber } ?: this
}

/** A saved page beyond the end was clamped by the viewer. Drawing that substitute page
 * cannot complete the book or erase an unfinished position in the longer edition. */
internal fun Position.komgaFinish(serverPageCount: Int, previous: BookProgress): Position? {
    val anchor = previous.openingPosition
    if (completed && anchor != null && !anchor.completed && anchor.page > page) return null
    return forServerPageCount(serverPageCount, anchor?.completed == true)
}

/** Selection and decoding can arrive in either order. Only the visible, decoded spread counts. */
internal class RenderedPageProgress(
    private val onSpreadChanged: (ReaderPage, Int) -> Unit = { _, _ -> },
) {
    // An edition can change without replacing the page slots. Only a draw of
    // the currently installed image(s) can confirm a visible position.
    private class Draw(val first: Any, val second: Any?, val end: Int)
    private val rendered = WeakHashMap<ReaderPage, Draw>()
    private var selected: ReaderPage? = null
    private var selectedSecond: ReaderPage? = null
    private var lastPage: ReaderPage? = null
    private var lastImage: Any? = null
    private var lastPosition: Position? = null
    private var lastEnd = -1
    private var lastSplitImage: Any? = null
    private var jump: Pair<ReaderPage, BookProgress>? = null

    /** A turn can supersede a candidate before pre-draw. Only deduplicate actual draws. */
    fun repeatedSplitDraw(page: ReaderPage): Boolean {
        val original = page.physicalPage
        val image = original.renderIdentity.takeIf { original.hasSplitPage && selectedSecond == null }
        val repeated = image != null && image === lastSplitImage
        lastSplitImage = image
        return repeated
    }

    /** The journal stays untouched until a matching visible image reaches the write queue. */
    fun requestServer(target: ReaderPage, expected: BookProgress): ReaderPage? {
        jump = target to expected
        return selected?.takeIf { displays(it, target) }
    }

    // The holder can have a three-second preview before the pager reports
    // selection. Only an explicit jump to its missing half must wait.
    fun waitingForServerSecond(second: ReaderPage?, decoded: ReaderPage?): Boolean =
        second != null && second !== decoded && jump?.first === second

    fun cancelServer(): ReaderPage? {
        val target = jump?.first ?: return null
        jump = null
        // Webtoon scrolling selects the restored page on the next layout. A
        // decode in the meantime must not turn the abandoned jump into a read.
        if (selected?.physicalPage === target || selectedSecond === target) {
            selected = null
            selectedSecond = null
            lastPage = null
        }
        return target
    }

    fun confirmServer(page: ReaderPage): BookProgress? {
        val (target, expected) = jump ?: return null
        if (!displays(page, target)) return null
        jump = null
        return expected
    }

    private fun displays(page: ReaderPage, target: ReaderPage): Boolean =
        visiblePosition(page) != null && (page.physicalPage === target || displayedSecond(page) === target)

    private fun renderedEnd(page: ReaderPage): Int? {
        val draw = rendered[page] ?: return null
        if (draw.first !== page.renderIdentity) return null
        if (draw.second != null && draw.second !== selectedSecond?.renderIdentity) return null
        return draw.end
    }

    fun displayedSecond(page: ReaderPage): ReaderPage? =
        selectedSecond?.takeIf { page === selected && renderedEnd(page) == it.index && it.chapter === page.chapter }

    // A slow second page may still be loading when the first page draws. Keep its
    // existing resume anchor, but never use this candidate for the HUD or completion.
    fun anchorSecondNumber(page: ReaderPage): Int? {
        displayedSecond(page)?.let { return it.number }
        val second = selectedSecond ?: return null
        if (selected !== page || renderedEnd(page) != page.index || second is InsertPage ||
            second.chapter !== page.chapter || second.index != page.index + 1 ||
            page.chapter.pages?.getOrNull(second.index) !== second ||
            page.fullPage || page.isolatedPage || second.fullPage
        ) return null
        return second.number
    }

    fun select(page: ReaderPage, second: ReaderPage?): Position? {
        val target = jump?.first
        if (target !== page.physicalPage && target !== second) cancelServer()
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
        lastSplitImage = null
    }

    fun render(page: ReaderPage, second: ReaderPage?): Position? {
        // Keep values free of ReaderPage references so a recycled chapter can be collected.
        val partner = second?.takeIf { it.chapter === page.chapter && it.index == page.index + 1 }
        rendered[page] = Draw(page.renderIdentity, partner?.renderIdentity, partner?.index ?: page.index)
        return progress(page)
    }

    fun visiblePosition(page: ReaderPage): Position? {
        if (page !== selected) return null
        val end = renderedEnd(page) ?: return null
        val pages = page.chapter.pages ?: return null
        if (pages.getOrNull(page.index) !== page.physicalPage) return null
        if (end != page.index && pages.getOrNull(end) !== selectedSecond) return null
        val completed = end == pages.lastIndex
        // Keep the first page as the resume anchor except when the spread finishes the book.
        return Position(if (completed) pages.size else page.index + 1, completed)
    }

    private fun progress(page: ReaderPage): Position? {
        val position = visiblePosition(page) ?: return null
        val end = displayedSecond(page)?.number ?: page.number
        val target = jump?.first
        if (target != null) {
            // The temporary first half of a spread must not replace the previous local page.
            if (!displays(page, target)) return null
        } else if (lastPage === page && lastImage === page.renderIdentity && lastPosition == position) {
            // A late second image changes the counter but must not enqueue another write.
            if (end != lastEnd) {
                lastEnd = end
                onSpreadChanged(page, end)
            }
            return null
        }
        lastEnd = end
        lastPage = page
        lastImage = page.renderIdentity
        lastPosition = position
        return position
    }
}
