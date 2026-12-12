package app.mihonsy.komga.ui

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.background
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EinkSeriesShelf(
    modifier: Modifier,
    client: KomgaApiClient,
    series: List<SeriesDto>,
    storageKey: String?,
    mode: LibraryDisplayMode,
    columns: Int,
    selectedIds: Set<String>,
    onOpen: (String) -> Unit,
    onLongClick: ((String) -> Unit)?,
    totalItems: Int? = null,
    subtitles: Map<String, SearchSeriesSubtitle> = emptyMap(),
    onNearEnd: (() -> Unit)? = null,
    showCount: Boolean = false,
) {
    val context = LocalContext.current
    val positions = remember(context) { context.getSharedPreferences("eink_shelf_position", Context.MODE_PRIVATE) }
    // A search only owns its transient screen. Never overwrite the library anchor or persist queries.
    var anchorId by rememberSaveable(storageKey) { mutableStateOf(storageKey?.let { positions.getString(it, null) }) }
    var anchorIndex by rememberSaveable(storageKey) {
        mutableIntStateOf(if (storageKey == null) 0 else positions.getInt("$storageKey:index", 0))
    }
    val index = remember(series, anchorId, anchorIndex) {
        series.indexOfFirst { it.id == anchorId }.takeIf { it >= 0 } ?: anchorIndex
    }
    fun save(index: Int) {
        val item = series.getOrNull(index) ?: return
        anchorId = item.id
        anchorIndex = index
        if (storageKey != null) positions.edit().putString(storageKey, item.id).putInt("$storageKey:index", index).apply()
    }
    val list = mode == LibraryDisplayMode.List
    val compact = mode == LibraryDisplayMode.CompactGrid
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.clipToBounds().padding(horizontal = 8.dp)) {
        val horizontal = ShelfPage.horizontalCards(maxWidth.value, (maxHeight - 48.dp).value, fontScale)
        val includeCount = showCount && maxWidth.value >= 360f * fontScale
        val twoLines = (maxHeight - 48.dp).value >= 12f + 42f * fontScale
        val page = ShelfPage.fit(maxWidth.value, (maxHeight - 48.dp).value, columns, list, compact, fontScale, series.size, index)
        val pages = totalItems?.takeIf { it > 0 }?.let { 1 + (it - 1) / page.capacity }
        val showEditions = !list && subtitles.isEmpty() && maxWidth / page.columns < 136.dp * fontScale &&
            (maxHeight - 48.dp) / page.rows >= 136.dp * fontScale &&
            (page.start until page.end).any { shelfEditionStart(KomgaTitles.series(series[it])) >= 0 }
        LaunchedEffect(page.number, page.capacity, series.size) {
            if (page.end + page.capacity >= series.size) onNearEnd?.invoke()
        }
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().pointerInput(page, series, storageKey) {
                    var distance = 0f
                    val threshold = 40.dp.toPx()
                    detectHorizontalDragGestures(
                        onDragStart = { distance = 0f },
                        onDragEnd = {
                            when {
                                distance < -threshold -> save(page.startAfter(1))
                                distance > threshold -> save(page.startAfter(-1))
                            }
                        },
                    ) { change, amount ->
                        distance += amount
                        change.consume()
                    }
                },
            ) {
                for (row in 0 until page.rows) {
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        for (col in 0 until page.columns) {
                            val i = page.start + row * page.columns + col
                            val item = series.getOrNull(i)
                            if (item == null) {
                                Spacer(Modifier.weight(1f))
                            } else key(item.id) {
                                val selected = item.id in selectedIds
                                Box(
                                    Modifier.weight(1f).fillMaxHeight().padding(2.dp)
                                        .semantics { this.selected = selected }
                                        .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface)
                                            .background(MaterialTheme.colorScheme.surfaceVariant) else Modifier)
                                        .combinedClickable(
                                            onClick = { save(i); onOpen(item.id) },
                                            onLongClick = onLongClick?.let { select -> { save(i); select(item.id) } },
                                        ).padding(4.dp),
                                ) {
                                    if (horizontal) {
                                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                                            if (twoLines) {
                                                KomgaCover(client, client.seriesThumbnailUrl(item.id), Modifier.width(44.dp).fillMaxHeight())
                                            }
                                            val name = KomgaTitles.series(item)
                                            val subtitle = subtitles[item.id]?.displayText()
                                            Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                                                ShelfSeriesTitle(
                                                    name,
                                                    editionLine = twoLines && subtitle == null && shelfEditionStart(name) >= 0,
                                                )
                                                if (twoLines && subtitle != null) {
                                                    ShelfSeriesTitle(subtitle, style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    } else if (list) {
                                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                                            KomgaCover(client, client.seriesThumbnailUrl(item.id), Modifier.width(46.dp).fillMaxHeight())
                                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                                ShelfSeriesTitle(KomgaTitles.series(item), style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    subtitles[item.id]?.displayText() ?: seriesSummary(item),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    } else {
                                        Column(Modifier.fillMaxSize()) {
                                            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                                KomgaCover(client, client.seriesThumbnailUrl(item.id), Modifier.fillMaxHeight())
                                            }
                                            val subtitle = subtitles[item.id]?.displayText()
                                            ShelfSeriesTitle(KomgaTitles.series(item), editionLine = showEditions)
                                            if (subtitle != null) ShelfSeriesTitle(subtitle, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().height(48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(enabled = page.number > 0, onClick = { save(page.startAfter(-1)) }) {
                    Text(stringResource(R.string.eink_shelf_previous))
                }
                val pageLabel = if (pages == null && onLongClick == null) {
                    stringResource(R.string.library_partial_page, page.number + 1)
                } else "${page.number + 1} / ${pages ?: page.pages}"
                val label = if (includeCount) {
                    stringResource(R.string.library_series_count, series.size) + "  ·  " + pageLabel
                } else pageLabel
                Text(label, fontWeight = FontWeight.Bold, maxLines = 1)
                TextButton(enabled = page.number + 1 < page.pages, onClick = { save(page.startAfter(1)) }) {
                    Text(stringResource(R.string.eink_shelf_next))
                }
            }
        }
    }
}
