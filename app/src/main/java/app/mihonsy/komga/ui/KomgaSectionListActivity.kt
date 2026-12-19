package app.mihonsy.komga.ui

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.EinkMotion
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator
import app.mihonsy.komga.data.download.DownloadUiState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as composeStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.sync.ProgressJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

private const val SECTION_PAGE_SIZE = 200

/**
 * Komiho M3.10: full list for a Home section ("全部" button).
 * Loads section pages on demand and shows them as a compact grid;
 * tapping an item opens the series detail / reader.
 */
class KomgaSectionListActivity : KomgaBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sectionName = intent.getStringExtra("section").orEmpty()
        val section = runCatching { HomeSection.valueOf(sectionName) }.getOrDefault(
            HomeSection.RecentlyUpdatedSeries,
        )
        val client = shelfClient() ?: return
        setContent {
            KomihoTheme {
                // Komiho: 二级页面复用主界面的 rail（平板 AUTO/左/右 时），不再「全屏无导航」。
                val navPrefs = remember { KomgaPreferences(applicationContext) }
                KomgaSecondaryNavHost(navPrefs) { modifier ->
                    key(client, section) { KomgaSectionListScreen(client, section, modifier) }
                }
            }
        }
    }
}

@Composable
private fun KomgaSectionListScreen(client: KomgaApiClient, section: HomeSection, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }
    val scope = rememberCoroutineScope()
    // A successful edit with a lost reply can remove the last row from the current
    // filter. Keep the result outside the shelf until the user dismisses it.
    val selection = rememberBatchSelection(client, section.name)

    val pager = remember(client, section) { SectionPager() }
    val series = pager.content.series
    val books = pager.content.books
    val error = pager.error
    val loading = pager.loading
    val hasContent = !pager.content.isEmpty
    val revision = pager.revision
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val configuration = LocalConfiguration.current
    val isLandscape = remember(configuration) {
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    // Column count for this page's grid (0 = auto).
    val columns = if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns

    val resumePolicy = rememberShelfResumePolicy(client to section, force = { pager.error != null }) { reload ->
        if (reload) pager.refresh()
    }
    val journal = remember(context) { ProgressJournal(context.applicationContext) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(pager, revision, lifecycle) {
        pager.load(fetch = { page ->
            // Let the current page finish, but do not start another batch while
            // the user is in the reader or has switched to another application.
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
            if (revision != pager.revision) throw kotlinx.coroutines.CancellationException()
            section.loadPage(client, SECTION_PAGE_SIZE, page)
        }) { rows ->
            withContext(Dispatchers.IO) {
                val projected = projectSeriesProgress(rows, client::bookUrl, journal::read) { emptyMap() }
                if (section == HomeSection.ContinueReading) projected.byReadingStatus(ReadFilter.InProgress)
                else projected
            }
        }
    }

    // Read directly from prefs every recomposition so the TopAppBar toggle
    // shows the current mode across the whole app.
    // Book-level display mode (independent from the series shelf).
    val mode = LibraryDisplayMode.fromPref(prefs.bookDisplayMode)
    var displayOpen by remember { mutableStateOf(false) }

    val visibleCount = books.size + series.size
    if (pager.hasMore && !loading && error == null && !selection.active && hasContent) {
        LaunchedEffect(pager, revision, mode) {
            snapshotFlow {
                if (mode == LibraryDisplayMode.List) listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                else gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            }.first { it != null && it >= visibleCount - 12 }
            if (revision == pager.revision && !selection.active) pager.more()
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                title = {
                    Column {
                        Text(section.labelText(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val subtitle = when {
                            loading && hasContent -> composeStringResource(R.string.shelf_loading)
                            pager.total > SECTION_PAGE_SIZE || pager.hasMore -> if (pager.total > 0) {
                                "${pager.loadedCount} / ${pager.total}"
                            } else pager.loadedCount.toString()
                            else -> null
                        }
                        if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                },
                actions = {
                    if (!loading && hasContent && error != null) {
                        TextButton(enabled = !selection.marking, onClick = { if (!selection.marking) pager.retry() }) {
                            Text(if (pager.appendFailed) composeStringResource(R.string.shelf_retry_more) else stringResource(MR.strings.action_retry))
                        }
                    } else if (!loading && error == null && pager.hasMore) {
                        TextButton(enabled = !selection.marking, onClick = { if (!selection.marking) pager.more() }) {
                            Text(composeStringResource(R.string.shelf_more))
                        }
                    }
                    ShelfDisplayOptions { displayOpen = true }
                },
            )
        },
    ) { padding ->
        when {
            // Keep the shelf and its unconfirmed selection mounted during a refresh.
            loading && !hasContent -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = EinkMotion.isAnimationOff)
            }
            error != null && !hasContent -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(composeStringResource(error), color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = pager::retry) { Text(stringResource(MR.strings.action_retry)) }
                }
            }
            !hasContent -> EmptySection(selection, Modifier.fillMaxSize().padding(padding))
            else -> Box(Modifier.fillMaxSize().padding(padding)) {
                if (section.isSeries) {
                    SeriesShelf(client, series, mode, columns, listState = listState, gridState = gridState) { s ->
                        resumePolicy.childOpened()
                        context.startActivity(
                            android.content.Intent(context, KomgaSeriesActivity::class.java)
                                .putExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT, client.readerScope)
                                .putExtra("seriesId", s),
                        )
                    }
                } else {
                    BookShelf(
                        client = client,
                        books = books,
                        selection = selection,
                        // A progress change can remove every row. Block a second write
                        // on the old rows immediately, even before recomposition.
                        canEditSelection = { revision == pager.revision && pager.canEdit },
                        canSelectAll = pager.canSelectAll,
                        listState = listState,
                        gridState = gridState,
                        mode = mode,
                        columns = columns,
                        onBookClick = { b ->
                            resumePolicy.childOpened()
                            scope.launch {
                                runCatching {
                                    KomgaReaderLauncher.open(
                                        context, client, b, books.firstOrNull { it.id == b }, returnToCaller = true,
                                    )
                                }.onFailure {
                                    if (it is kotlinx.coroutines.CancellationException) throw it
                                    android.widget.Toast.makeText(
                                        context, R.string.dashboard_open_error, android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        },
                        onDataChanged = pager::refresh,
                    )
                }
            }
        }
    }

    var dialogMode by remember { mutableStateOf(mode) }
    var dialogColumns by remember {
        mutableStateOf(if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns)
    }
    if (displayOpen) {
        DisplaySettingsDialog(
            displayMode = dialogMode,
            onModeChange = {
                dialogMode = it
                prefs.bookDisplayMode = it.prefValue
            },
            columnCount = dialogColumns,
            isLandscape = isLandscape,
            onColumnChange = {
                dialogColumns = it
                if (isLandscape) prefs.libraryLandscapeColumns = it else prefs.libraryPortraitColumns = it
            },
            onDismiss = { displayOpen = false },
        )
    }
}

@Composable
private fun EmptySection(selection: BatchSelection, modifier: Modifier) {
    val notice = selection.notice
    BackHandler(enabled = notice != null) { selection.close() }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (notice != null) {
            Text(notice, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = selection::close) { Text(stringResource(MR.strings.action_ok)) }
            Spacer(Modifier.height(12.dp))
        }
        Text(stringResource(MR.strings.empty_section_list))
    }
}

/**
 * Compact book card. titleInside=true overlays the title on the cover's
 * bottom (compact grid); false puts it below the cover (comfortable grid).
 */
@Composable
fun BookShelfCard(
    client: KomgaApiClient,
    book: BookDto,
    seriesContext: String? = null,
    modifier: Modifier = Modifier,
    titleInside: Boolean = false,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onLongClickLabel: String? = null,
    showDownload: Boolean = false,
    downloadState: DownloadUiState? = DownloadUiState.NONE,
    onDownloadClick: () -> Unit = {},
    marker: String? = null,
    selecting: Boolean = false,
) {
    val windowHeight = LocalWindowInfo.current.containerDpSize.height
    // Leave room for two lines of title and the 48 dp download target even if
    // the first row is the only one that fits. Keep the complete cover visible.
    val cover = if (showDownload && windowHeight < 480.dp) {
        Modifier.widthIn(max = windowHeight * 0.22f)
    } else Modifier
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent,
        border = when {
            selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            marker != null && !selecting -> BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)
            else -> null
        },
        modifier = modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel),
    ) {
        Column {
            Box(
                modifier = cover
                    .align(Alignment.CenterHorizontally)
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f),
            ) {
                KomgaCover(
                    client = client,
                    url = client.bookThumbnailUrl(book.id),
                    modifier = Modifier.fillMaxSize(),
                )
                // Keep the page label and the download control apart on narrow grids.
                if (!showDownload && book.readProgress != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
                    ) {
                        Text(
                            text = bookProgressLabel(book),
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                if (marker != null) {
                    SeriesVolumeMarker(marker, Modifier.align(Alignment.BottomStart))
                }
                if (titleInside && !showDownload) {
                    // Title overlaid on the cover bottom with a dark scrim.
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                coverCaptionBrush(0.65f),
                            )
                            .padding(horizontal = 6.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = book.titledWithNumber(seriesContext ?: book.seriesTitle),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        book.seriesTitle?.takeIf { seriesContext == null }?.let {
                            ShelfSeriesTitle(
                                name = it,
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
            if (!titleInside || showDownload) {
                // Reserve two text lines at the user's font size so progress and downloads
                // stay aligned across a row containing both short and wrapped titles.
                val inset = if (showDownload) 6.dp else 0.dp
                Text(
                    text = book.titledWithNumber(seriesContext ?: book.seriesTitle),
                    style = MaterialTheme.typography.bodySmall,
                    minLines = if (showDownload) 2 else 1,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = inset, end = inset, top = if (showDownload) 6.dp else 4.dp),
                )
                book.seriesTitle?.takeIf { seriesContext == null }?.let {
                    ShelfSeriesTitle(
                        name = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        editionLine = shelfEditionStart(it) >= 0,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
            if (showDownload) {
                // Keep the full cover visible. Let the button wrap below long page counts
                // rather than shrinking its touch target or truncating the reader's progress.
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(start = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        bookProgressLabel(book),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.align(Alignment.CenterVertically),
                    )
                    if (selecting) BookSelectionIndicator(selected) else DownloadBadge(
                        state = downloadState,
                        onDownloadClick = onDownloadClick,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
        }
    }
}
