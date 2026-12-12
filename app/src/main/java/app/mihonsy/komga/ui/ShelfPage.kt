package app.mihonsy.komga.ui

internal data class ShelfPage(val columns: Int, val rows: Int, val count: Int, val anchor: Int) {
    val capacity = columns * rows
    val pages = if (count == 0) 0 else 1 + (count - 1) / capacity
    val number = if (pages == 0) 0 else anchor.coerceIn(0, count - 1) / capacity
    val start = number * capacity
    val end = (start + capacity).coerceAtMost(count)

    fun startAfter(direction: Int): Int = (number + direction).coerceIn(0, (pages - 1).coerceAtLeast(0)) * capacity

    companion object {
        // Leave room for a legible title beside the thumbnail when there is too
        // little height for a cover with the title underneath it.
        fun horizontalCards(width: Float, height: Float, fontScale: Float): Boolean =
            width >= 360f && height < 112f * fontScale.coerceIn(1f, 1.6f)

        fun fit(width: Float, height: Float, columns: Int, list: Boolean, compact: Boolean, fontScale: Float, count: Int, anchor: Int): ShelfPage {
            if (horizontalCards(width, height, fontScale)) {
                val fit = (width / (172f * fontScale.coerceAtLeast(1f))).toInt().coerceAtLeast(1)
                val limit = if (list) 1 else columns.takeIf { it > 0 } ?: 10
                return ShelfPage(minOf(fit, limit), 1, count, anchor)
            }
            val minWidth = if (compact) 96 else 128
            val across = when {
                list -> 1
                columns > 0 -> columns.coerceIn(1, 10)
                else -> (width / minWidth).toInt().coerceIn(1, 10)
            }
            val idealHeight = if (list) {
                maxOf(72f, 44f * fontScale + 12f)
            } else {
                (width / across) * 1.33f + (if (compact) 20f else 42f) * fontScale
            }
            val down = (height / idealHeight.coerceAtLeast(1f)).toInt().coerceAtLeast(1)
            return ShelfPage(across, down, count, anchor)
        }
    }
}
