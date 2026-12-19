package app.mihonsy.komga.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R

@Composable
internal fun seriesSummary(series: SeriesDto): String = when {
    series.booksInProgressCount > 0 -> pluralStringResource(
        R.plurals.shelf_read_counts, series.booksCount,
        series.booksCount, series.booksReadCount, series.booksInProgressCount, series.booksUnreadCount,
    )
    else -> stringResource(R.string.series_books_summary, series.booksCount, series.booksReadCount, series.booksUnreadCount)
}

/** Keep a short, explicit edition intact, including its leading digit, on a compact card. */
internal fun shelfEditionStart(name: String): Int {
    val divider = name.lastIndexOf(" · ")
    if (divider <= 0) return -1
    val start = divider + 3
    val edition = name.substring(start)
    return if (edition.length in 1..6 && edition.isNotBlank()) start else -1
}

@Composable
internal fun ShelfSeriesTitle(
    name: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.labelLarge,
    color: Color = Color.Unspecified,
    editionLine: Boolean = false,
) {
    val split = remember(name) { shelfEditionStart(name) }
    if (editionLine) {
        Column(modifier.clearAndSetSemantics { text = AnnotatedString(name) }) {
            Text(
                if (split < 0) name else name.take(split - 3), color = color, style = style,
                maxLines = 1, softWrap = false,
                overflow = if (split < 0) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
            )
            Text(
                if (split < 0) "" else name.drop(split), color = color, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
            )
        }
        return
    }
    if (split < 0) {
        Text(name, modifier, color = color, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis)
        return
    }
    // Measure the suffix first. A single accessible title still matches the unshortened name.
    Row(modifier.clearAndSetSemantics { text = AnnotatedString(name) }) {
        Text(
            name.take(split), Modifier.weight(1f, fill = false).alignByBaseline(),
            color = color, style = style, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
        Text(
            name.drop(split), Modifier.alignByBaseline(), color = color, style = style,
            maxLines = 1, softWrap = false, overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

// Keep the exact original title for accessibility and offline recents. A subtitle alone is
// insufficient evidence to split filenames or titles containing punctuation.
private val recentVolume = Regex(""" · (?=(?:第\s*\d+(?:\.\d+)?\s*[卷巻册冊集话話]|(?:vol(?:ume)?\.?\s*)?\d+(?:\.\d+)?(?: · |$)))""", RegexOption.IGNORE_CASE)

internal fun splitRecentTitle(title: String): Pair<String, String>? {
    val separator = recentVolume.find(title)?.range ?: return null
    if (separator.first == 0) return null
    return title.take(separator.first) to title.substring(separator.last + 1)
}

@Composable
internal fun RecentShelfTitle(title: String, featured: Boolean, compact: Boolean, modifier: Modifier) {
    val parts = remember(title, compact) { if (compact) splitRecentTitle(title) else null }
    val style = if (featured) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium
    if (parts == null) {
        Text(title, modifier, style = style, maxLines = if (featured) 3 else 2, overflow = TextOverflow.Ellipsis)
    } else {
        Column(modifier.clearAndSetSemantics { text = AnnotatedString(title) }) {
            ShelfSeriesTitle(parts.first, style = style)
            val volume = parts.second
            // Wrap between the volume number and subtitle, never just before the last glyph.
            if (featured && " · " in volume) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        volume.substringBefore(" · "), modifier = Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        volume.substringAfter(" · "), modifier = Modifier.alignByBaseline(),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    volume, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (featured) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun bookCaption(book: BookDto, useMetadata: Boolean): Pair<String, String> {
    val series = book.seriesTitle.orEmpty().trim()
    val volume = if (useMetadata) book.titledWithNumber(useMetadata = true) else KomgaTitles.originalBookName(book)
    return series.takeUnless { it.equals(volume, ignoreCase = true) }.orEmpty() to volume
}

@Composable
internal fun ShelfBookTitle(book: BookDto, overlay: Boolean = false, list: Boolean = false) {
    val metadata = KomgaTitles.current()
    val (series, volume) = remember(book, metadata) { bookCaption(book, metadata) }
    val color = if (overlay) Color.White else Color.Unspecified
    val style = when {
        overlay -> MaterialTheme.typography.labelSmall
        list -> MaterialTheme.typography.bodyMedium
        else -> MaterialTheme.typography.bodySmall
    }
    Column {
        if (series.isNotBlank()) ShelfSeriesTitle(series, style = style, color = color)
        if (volume.isNotBlank()) {
            Text(
                volume,
                style = style,
                color = color,
                maxLines = 1,
                softWrap = false,
                overflow = if (metadata) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
            )
        }
    }
}
