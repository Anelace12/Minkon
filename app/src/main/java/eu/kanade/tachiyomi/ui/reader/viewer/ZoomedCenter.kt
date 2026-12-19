package eu.kanade.tachiyomi.ui.reader.viewer

import kotlin.math.abs

internal class ZoomedCenter(private val x: Float, private val y: Float, private val scale: Float) {
    /** The image can release interception after reaching its edge. A drag that
     * already moved it should not also turn the page when the finger lifts. */
    fun consumedDrag(end: ZoomedCenter?, touchSlop: Int): Boolean =
        end == null || end.scale != scale ||
            abs(end.x - x) * scale > touchSlop || abs(end.y - y) * scale > touchSlop
}
