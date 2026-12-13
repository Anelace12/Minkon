@file:Suppress("PackageDirectoryMismatch")

package androidx.recyclerview.widget

import android.content.Context
import androidx.recyclerview.widget.RecyclerView.NO_POSITION

/** Count a visible ending or a strip covering the viewport, never a peek at the next strip. */
internal fun isWebtoonReadingItem(start: Int, end: Int, childStart: Int, childEnd: Int): Boolean =
    maxOf(start, childStart) < minOf(end, childEnd) && (childEnd <= end || childStart <= start)

/**
 * Layout manager used by the webtoon viewer. Item prefetch is disabled because the extra layout
 * space feature is used which allows setting the image even if the holder is not visible,
 * avoiding (in most cases) black views when they are visible.
 *
 * This layout manager uses the same package name as the support library in order to use a package
 * protected method.
 */
class WebtoonLayoutManager(context: Context, extraLayoutSpace: Int) : LinearLayoutManager(context) {

    // MihonSY: made mutable so the tap-scroll distance can be changed at runtime from settings
    var extraLayoutSpace: Int = extraLayoutSpace

    init {
        isItemPrefetchEnabled = false
    }

    /**
     * Returns the custom extra layout space.
     */
    @Deprecated("Deprecated in Java")
    override fun getExtraLayoutSpace(state: RecyclerView.State): Int {
        return extraLayoutSpace
    }

    /**
     * Extra layout space can include an entire previous page ending exactly at the top.
     * A jump aligns the requested page with that edge, even for strips taller than the screen.
     */
    fun findLastEndVisibleItemPosition(): Int {
        ensureLayoutState()
        val callback = if (mOrientation == HORIZONTAL) {
            mHorizontalBoundCheck
        } else {
            mVerticalBoundCheck
        }.mCallback
        val start = callback.parentStart
        val end = callback.parentEnd
        for (i in childCount - 1 downTo 0) {
            val child = getChildAt(i)!!
            val childStart = callback.getChildStart(child)
            val childEnd = callback.getChildEnd(child)
            if (isWebtoonReadingItem(start, end, childStart, childEnd)) {
                return getPosition(child)
            }
        }
        return NO_POSITION
    }
}
