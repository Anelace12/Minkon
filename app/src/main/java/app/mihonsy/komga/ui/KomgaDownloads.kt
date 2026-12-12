package app.mihonsy.komga.ui

import android.content.Context
import android.provider.DocumentsContract
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.download.KomgaBookDownloader
import app.mihonsy.komga.data.download.KomgaDownloadEvent
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.source.KomgaSource
import coil3.compose.SubcomposeAsyncImage
import eu.kanade.presentation.theme.einkArtworkFilter
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.EinkMotion
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private data class DownloadedChapter(
    val bookId: String,
    val bookName: String,
    val entry: KomgaDownloadEntry,
    val available: Boolean,
    val changed: Boolean,
)

// Another screen can replace this book while the downloads tab is in the background.
// A failure belongs to the confirmed snapshot, a success to the newly committed path.
internal sealed interface ReplacementOutcome {
    fun messageFor(entry: KomgaDownloadEntry): Int?

    data class Completed(val path: String) : ReplacementOutcome {
        override fun messageFor(entry: KomgaDownloadEntry) =
            R.string.download_complete.takeIf { path.isNotBlank() && entry.path == path }
    }

    data class Failed(val original: KomgaDownloadEntry, val reason: Int) : ReplacementOutcome {
        override fun messageFor(entry: KomgaDownloadEntry) = reason.takeIf { entry == original }
    }
}

internal fun downloadRowStatus(busy: Boolean, changed: Boolean, available: Boolean, outcome: Int?): Int? = when {
    busy -> R.string.ui_download_busy
    outcome == R.string.ui_download_busy || outcome == R.string.download_record_changed -> outcome
    outcome != null && outcome != R.string.download_complete -> R.string.download_replace_failed
    changed -> R.string.download_changed
    !available -> R.string.download_unavailable
    else -> outcome
}

private data class DownloadedSeries(
    val identityKey: String,
    val seriesName: String,
    val coverPath: String = "",
    val totalBooks: Int = 0,
    val chapters: List<DownloadedChapter>,
)

private fun downloadedSeriesIdentity(store: KomgaDownloadStore, bookId: String, entry: KomgaDownloadEntry): String {
    entry.seriesId.takeIf(String::isNotBlank)?.let { return "series:$it" }
    val path = entry.path
    val localPath = runCatching {
        if (path.startsWith("content://") || path.startsWith("file://")) store.fileFor(path)?.filePath else path
    }.getOrNull()?.takeIf(String::isNotBlank)
    if (localPath != null) return "folder:${File(localPath).parentFile?.absolutePath ?: localPath}"
    if (path.startsWith("content://")) {
        val uri = runCatching { path.toUri() }.getOrNull()
        val documentId = uri?.let { runCatching { DocumentsContract.getDocumentId(it) }.getOrNull() }
        val parentDocumentId = documentId?.substringBeforeLast('/', "")?.takeIf(String::isNotBlank)
        if (uri?.authority != null && parentDocumentId != null) return "document:${uri.authority}:$parentDocumentId"
    }
    return "book:$bookId"
}

// A count of downloaded files alone gives no information about the size of the series.
internal fun knownSeriesTotal(entries: List<KomgaDownloadEntry>, legacyTotal: Int?): Int? {
    val latest = entries.filter { it.totalBooks > 0 }.maxByOrNull { it.completedAt }
    return (latest?.totalBooks ?: legacyTotal)?.takeIf { it > 0 && it >= entries.size }
}

private suspend fun readDownloadShelf(
    context: Context,
    client: KomgaApiClient,
    store: KomgaDownloadStore,
    metadata: Boolean,
): List<DownloadedSeries> {
    val unknownSeries = context.getString(R.string.unknown_series)
    val unknownFile = context.getString(R.string.unknown_file)
    val mangaRepo = Injekt.get<MangaRepository>()
    val chapterRepo = Injekt.get<ChapterRepository>()
    // Resolve display names from the local catalogue with the stored download index as fallback.
    val grouped = store.allDownloaded()
        .toList().groupBy { (bookId, entry) -> downloadedSeriesIdentity(store, bookId, entry) }
    return grouped.map { (identityKey, entries) ->
        val first = entries.first().second
        val seriesId = first.seriesId
        val manga = seriesId.takeIf(String::isNotBlank)?.let {
            mangaRepo.getMangaByUrlAndSourceId(client.seriesUrl(it), KomgaSource.ID)
        }
        val directory = manga?.let { chapterRepo.getChapterByMangaId(it.id).associateBy { ch -> ch.url } }.orEmpty()
        val sample = directory[client.bookUrl(entries.first().first)]
        val meta = seriesId.takeIf { it.isNotBlank() }?.let { store.getSeriesMeta(it) }
        val seriesName = KomgaNameCache.readerTitles(
            manga?.ogTitle ?: first.seriesName, null, manga?.memo, sample?.memo, metadata,
        ).series.orEmpty().ifBlank { first.seriesName.ifBlank { meta?.seriesName?.trim().orEmpty().ifBlank { unknownSeries } } }
        // 封面来源：系列 meta 优先；单本下载没写 meta 但已存 _covers/<seriesId>.jpg，兜底读之。
        val coverPath = meta?.coverPath?.takeIf { it.isNotBlank() && File(it).exists() }
            ?: seriesId.takeIf { it.isNotBlank() }?.let {
                val f = store.coverFile(it)
                if (f.exists()) f.absolutePath else ""
            } ?: ""
        val chapters = entries.map { (bid, e) ->
            val chapter = directory[client.bookUrl(bid)]
            val name = KomgaNameCache.storedLabel(chapter?.name) ?: KomgaNameCache.storedLabel(e.bookName)
                ?: runCatching { store.fileFor(e.path)?.name?.takeIf(String::isNotBlank) }.getOrNull()
                ?: if (e.number > 0) context.getString(R.string.downloaded_book_number, e.number) else unknownFile
            val title = KomgaNameCache.readerTitles(
                seriesName, name, manga?.memo, chapter?.memo, metadata,
            ).book.orEmpty().ifBlank { name }
            val copy = store.localCopy(e)
            DownloadedChapter(
                bookId = bid,
                bookName = bookLabelInSeries(title, seriesName, metadata),
                entry = e,
                available = copy?.changed == false,
                changed = copy?.changed == true,
            )
        }.sortedWith(
            compareBy<DownloadedChapter> { it.entry.number.takeIf { number -> number > 0 } ?: Int.MAX_VALUE }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.bookName }
                .thenBy { it.bookId },
        )
        DownloadedSeries(
            identityKey = identityKey,
            seriesName = seriesName,
            coverPath = coverPath,
            totalBooks = knownSeriesTotal(chapters.map { it.entry }, meta?.totalBooks) ?: 0,
            chapters = chapters,
        )
    }.sortedBy { it.seriesName }
}

private data class DeleteDownloads(
    val series: String,
    val targets: List<DownloadedChapter>,
    val single: Boolean,
)

@Composable
internal fun ConfirmDownloadAgain(
    title: String,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.download_again_title)) },
        text = { Text(stringResource(R.string.download_again_message, title)) },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = enabled) { Text(stringResource(R.string.download_again)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun DownloadsTab(client: KomgaApiClient, onBookClick: suspend (String) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val store = remember(client.readerScope) { KomgaDownloadStore(context.applicationContext, client.readerScope) }
    val metadata = KomgaTitles.current()
    var shelf by remember(store) { mutableStateOf<List<DownloadedSeries>?>(null) }
    var loadError by remember(store) { mutableStateOf(false) }
    var revision by remember(store) { mutableIntStateOf(0) }
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(client.readerScope) { mutableStateOf(listOf<String>()) }
    var confirmation by remember(store) { mutableStateOf<DeleteDownloads?>(null) }
    var replacement by remember(store) { mutableStateOf<DownloadedChapter?>(null) }
    val outcomes = remember(store) { mutableStateMapOf<String, ReplacementOutcome>() }
    val active by store.activeBookIds.collectAsState(initial = emptySet())
    var removing by remember(store) { mutableStateOf(false) }
    var failures by remember(store) { mutableIntStateOf(0) }
    var opening by remember(store) { mutableStateOf(false) }
    var awaitingRescan by remember(store) { mutableStateOf(false) }

    // The file manager may change the file at the same path without updating the index.
    // Discard only pending prompts. Confirmed work uses the screen scope independently.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE, owner) {
        confirmation = null
        replacement = null
        awaitingRescan = true
    }

    LaunchedEffect(store, revision, metadata, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                shelf = withContext(Dispatchers.IO) { readDownloadShelf(context, client, store, metadata) }
                loadError = false
                awaitingRescan = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                loadError = true
            }
        }
    }

    replacement?.let { item ->
        ConfirmDownloadAgain(
            title = item.bookName,
            enabled = !removing && item.bookId !in active,
            onDismiss = { replacement = null },
            onConfirm = confirm@{
                if (replacement !== item || store.isActive(item.bookId)) return@confirm
                replacement = null
                outcomes.remove(item.bookId)
                scope.launch {
                    val entry = item.entry
                    KomgaBookDownloader(client, store).downloadBook(
                        item.bookId,
                        entry.seriesName,
                        entry.seriesId,
                        entry.bookName,
                        entry.number,
                        coverUrl = entry.seriesId.takeIf { it.isNotBlank() }?.let(client::seriesThumbnailUrl),
                        replacing = entry,
                    ).collect { result ->
                        when (result) {
                            is KomgaDownloadEvent.Completed -> outcomes[item.bookId] = ReplacementOutcome.Completed(result.path)
                            is KomgaDownloadEvent.Error -> outcomes[item.bookId] = ReplacementOutcome.Failed(entry, result.reason)
                            else -> Unit
                        }
                    }
                    revision++
                }
            },
        )
    }
    confirmation?.let { request ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(stringResource(R.string.download_remove_title)) },
            text = {
                Text(
                    if (request.single) {
                        stringResource(R.string.download_remove_book, request.series, request.targets.single().bookName)
                    } else {
                        stringResource(R.string.download_remove_series, request.series, request.targets.size)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (removing || confirmation !== request) return@TextButton
                    confirmation = null
                    removing = true
                    failures = 0
                    scope.launch {
                        try {
                            // Only touch the exact book entries captured when opening this dialog.
                            for (item in request.targets) {
                                if (!withContext(Dispatchers.IO) { store.deleteWithFile(item.bookId, item.entry) }) failures++
                                else outcomes.remove(item.bookId)
                            }
                        } finally {
                            removing = false
                            revision++
                        }
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmation = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    val seriesList = shelf.orEmpty()
    val actionsEnabled = !opening && !removing && !loadError && !awaitingRescan
    Column(Modifier.fillMaxSize()) {
        val notice = when {
            removing -> stringResource(R.string.download_removing)
            failures > 0 -> stringResource(R.string.download_remove_failed, failures)
            loadError -> stringResource(R.string.load_failed_short)
            seriesList.any { s -> s.chapters.any { it.changed } } -> stringResource(R.string.download_changed_hint)
            seriesList.any { s -> s.chapters.any { !it.available } } -> stringResource(R.string.download_check_storage)
            else -> null
        }
        if (notice != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (!removing) {
                    TextButton(onClick = { failures = 0; outcomes.clear(); revision++ }) { Text(stringResource(R.string.tab_refresh)) }
                }
            }
            HorizontalDivider()
        }
        when {
            shelf == null && !loadError -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = EinkMotion.isAnimationOff)
            }
            seriesList.isEmpty() && !loadError -> Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.Download, null, Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.downloads_empty), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.downloads_empty_hint), style = MaterialTheme.typography.bodySmall)
            }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
                for (series in seriesList) {
                    val isOpen = series.identityKey in expanded
                    item(key = "series/${series.identityKey}") {
                        DownloadSeriesRow(
                            series, isOpen, enabled = actionsEnabled && series.chapters.none { it.bookId in active },
                            onToggle = {
                                expanded = if (isOpen) expanded - series.identityKey else expanded + series.identityKey
                            },
                            onDelete = { targets -> confirmation = DeleteDownloads(series.seriesName, targets, false) },
                        )
                    }
                    if (isOpen) items(series.chapters, key = { "book/${it.bookId}" }) { item ->
                        val busy = item.bookId in active
                        val enabled = actionsEnabled && !busy
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = item.available && enabled) {
                                    if (!opening) {
                                        opening = true
                                        scope.launch {
                                            try { onBookClick(item.bookId) } finally { opening = false }
                                        }
                                    }
                                }
                                .padding(start = 24.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.bookName, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val outcome = outcomes[item.bookId]?.messageFor(item.entry)
                                val status = downloadRowStatus(busy, item.changed, item.available, outcome)
                                if (status != null) {
                                    val label = if (status == R.string.download_replace_failed && outcome != null) {
                                        stringResource(status, stringResource(outcome))
                                    } else stringResource(status)
                                    Text(label, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            IconButton(onClick = { replacement = item }, enabled = enabled) {
                                if (busy) {
                                    Icon(Icons.Outlined.HourglassEmpty, stringResource(R.string.download_active_named, item.bookName))
                                } else {
                                    Icon(Icons.Filled.Refresh, stringResource(R.string.download_replace_named, item.bookName))
                                }
                            }
                            if (item.available || item.changed) IconButton(
                                onClick = { confirmation = DeleteDownloads(series.seriesName, listOf(item), true) },
                                enabled = enabled,
                            ) {
                                Icon(Icons.Filled.Delete, stringResource(R.string.download_delete_named, item.bookName))
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadSeriesRow(
    series: DownloadedSeries,
    expanded: Boolean,
    enabled: Boolean,
    onToggle: () -> Unit,
    onDelete: (List<DownloadedChapter>) -> Unit,
) {
    val available = remember(series) { series.chapters.filter { it.available } }
    val unavailable = series.chapters.size - available.size
    val expandState = stringResource(if (expanded) R.string.download_expanded else R.string.download_collapsed)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).semantics { stateDescription = expandState }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(44.dp, 58.dp),
        ) {
            if (series.coverPath.isNotBlank()) {
                SubcomposeAsyncImage(
                    model = File(series.coverPath),
                    colorFilter = einkArtworkFilter(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Book, null) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            ShelfSeriesTitle(series.seriesName, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                when {
                    unavailable > 0 -> stringResource(R.string.download_availability, available.size, unavailable)
                    series.totalBooks > 0 -> stringResource(R.string.download_progress, available.size, series.totalBooks)
                    else -> stringResource(R.string.download_count_only, available.size)
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (available.isNotEmpty()) IconButton(onClick = { onDelete(available) }, enabled = enabled) {
            Icon(Icons.Filled.Delete, stringResource(R.string.download_delete_named, series.seriesName))
        }
        Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
    }
    HorizontalDivider()
}
