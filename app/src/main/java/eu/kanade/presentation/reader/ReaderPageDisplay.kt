package eu.kanade.presentation.reader

/** The resume anchor can remain on the first page even when both pages are on screen. */
internal class ReaderPageDisplay(
    val first: Int,
    last: Int,
    val total: Int,
) {
    private val end = if (last == first + 1 && last <= total) last else first
    val label = when {
        first !in 1..total -> ""
        first == end -> first.toString()
        else -> "$first-$end"
    }
    val counter = if (label.isEmpty()) "—" else "$label / $total"
    val percent = if (label.isEmpty()) "—" else "${end.toLong() * 100 / total}%"
}
