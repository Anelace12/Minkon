package app.mihonsy.komga.ui

internal data class ShelfPage(val columns: Int, val rows: Int, val count: Int, val anchor: Int) {
    val capacity = columns * rows
    val pages = if (count == 0) 0 else 1 + (count - 1) / capacity
    val number = if (pages == 0) 0 else anchor.coerceIn(0, count - 1) / capacity
    val start = number * capacity
    val end = (start + capacity).coerceAtMost(count)

    fun startAfter(direction: Int): Int = (number + direction).coerceIn(0, (pages - 1).coerceAtLeast(0)) * capacity

    companion object {
        fun fit(width: Float, height: Float, columns: Int, list: Boolean, compact: Boolean, fontScale: Float, count: Int, anchor: Int): ShelfPage {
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
