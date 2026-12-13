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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.sync.ProgressJournal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Komiho M3.10: full list for a Home section ("全部" button).
 * Loads the whole section (series or books) and shows it as a compact grid;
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

    var series by remember { mutableStateOf<List<SeriesDto>>(emptyList()) }
    var books by remember { mutableStateOf<List<BookDto>>(emptyList()) }
    var error by remember { mutableStateOf<Int?>(null) }
    val hasContent = if (section.isSeries) series.isNotEmpty() else books.isNotEmpty()
    val configuration = LocalConfiguration.current
    val isLandscape = remember(configuration) {
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    // Column count for this page's grid (0 = auto).
    val columns = if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns

    var revision by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var loadedRevision by remember { androidx.compose.runtime.mutableIntStateOf(-1) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, section) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (!section.isSeries) when (event) {
                Lifecycle.Event.ON_PAUSE -> paused = true
                Lifecycle.Event.ON_RESUME -> if (paused) {
                    paused = false
                    revision++
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val journal = remember(context) { ProgressJournal(context.applicationContext) }
    var remoteBooks by remember { mutableStateOf<List<BookDto>>(emptyList()) }
    val request = revision
    val displayed = loadedRevision
    val loading = displayed != request
    LaunchedEffect(client, section, request) {
        error = null
        try {
            // Keep the original rows separate. An offline turn may move backwards,
            // and the next successful refresh can remove a finished book entirely.
            suspend fun project(rows: List<BookDto>) = withContext(Dispatchers.IO) {
                val projected = projectSeriesProgress(rows, client::bookUrl, journal::read) { emptyMap() }
                if (section == HomeSection.ContinueReading) projected.byReadingStatus(ReadFilter.InProgress)
                else projected
            }
            if (remoteBooks.isNotEmpty()) {
                val local = project(remoteBooks)
                if (revision != request) return@LaunchedEffect
                books = local
            }
            val content = section.load(client, 200)
            val updated = if (content.books.isEmpty()) emptyList() else project(content.books)
            if (revision != request) return@LaunchedEffect
            series = content.series
            remoteBooks = content.books
            books = updated
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (revision == request) error = listFailureMessage(e)
        } finally {
            if (revision == request) loadedRevision = request
        }
    }

    // Read directly from prefs every recomposition so the TopAppBar toggle
    // shows the current mode across the whole app.
    // Book-level display mode (independent from the series shelf).
    val mode = LibraryDisplayMode.fromPref(prefs.bookDisplayMode)
    var displayOpen by remember { mutableStateOf(false) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                title = {
                    Column {
                        Text(section.labelText(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (loading && hasContent) {
                            Text(composeStringResource(R.string.shelf_loading), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                actions = {
                    if (error != null && hasContent && !loading) {
                        TextButton(enabled = !selection.marking, onClick = { if (!selection.marking) revision++ }) {
                            Text(stringResource(MR.strings.action_retry))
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
                    error?.let { Text(composeStringResource(it), color = MaterialTheme.colorScheme.error) }
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { revision++ }) { Text(stringResource(MR.strings.action_retry)) }
                }
            }
            !hasContent -> EmptySection(selection, Modifier.fillMaxSize().padding(padding))
            else -> Box(Modifier.fillMaxSize().padding(padding)) {
                if (section.isSeries) {
                    SeriesShelf(client, series, mode, columns) { s ->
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
                        canEditSelection = { displayed == revision },
                        mode = mode,
                        columns = columns,
                        onBookClick = { b ->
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
                        onDataChanged = { revision++ },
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
