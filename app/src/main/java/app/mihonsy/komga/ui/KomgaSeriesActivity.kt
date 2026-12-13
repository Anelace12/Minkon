package app.mihonsy.komga.ui

import eu.kanade.tachiyomi.R
import android.content.res.Configuration
import androidx.compose.ui.res.stringResource as composeStringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import eu.kanade.tachiyomi.util.system.toast
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.source.KomgaSource
import tachiyomi.domain.history.repository.HistoryRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import eu.kanade.presentation.util.isTabletUi
import eu.kanade.tachiyomi.util.system.EinkMotion
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import app.mihonsy.komga.data.download.KomgaBookDownloader
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.download.DownloadUiState
import app.mihonsy.komga.data.download.KomgaDownloadEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.SeriesDto

/**
 * Komiho series detail (mihon book-detail style):
 * - Header: cover + read counts + status + tags + summary (no big title —
 *   the title is in the TopAppBar to avoid showing it twice)
 * - Authors are taken from the first book's metadata.authors since the
 *   series endpoint does not return authors
 * - Books are shown as a compact shelf grid (the same BookShelfCard used
 *   in section full lists)
 */
class KomgaSeriesActivity : KomgaBaseActivity() {
    companion object {
        internal const val EXTRA_SEARCH_ACCOUNT = "searchAccount"
    }

    override fun onNewIntent(intent: android.content.Intent) {
        val sameShelf = intent.getStringExtra("seriesId") == this.intent.getStringExtra("seriesId") &&
            intent.getStringExtra(EXTRA_SEARCH_ACCOUNT) == this.intent.getStringExtra(EXTRA_SEARCH_ACCOUNT)
        super.onNewIntent(intent)
        setIntent(intent)
        if (!sameShelf) recreate()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seriesId = intent.getStringExtra("seriesId").orEmpty()
        val client = shelfClient() ?: return
        setContent {
            KomihoTheme {
                // Komiho: 二级页面复用主界面的 rail（平板 AUTO/左/右 时），不再「全屏无导航」。
                val navPrefs = remember { KomgaPreferences(applicationContext) }
                KomgaSecondaryNavHost(navPrefs) { modifier ->
                    BoxWithConstraints(modifier) {
                        KomgaSeriesScreen(seriesId, client, maxWidth, maxHeight)
                    }
                }
            }
        }
    }
}

@Composable
private fun KomgaSeriesScreen(seriesId: String, client: KomgaApiClient, width: Dp, height: Dp) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }

    val configuration = LocalConfiguration.current
    val isLandscape = remember(configuration) {
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    // 每行数量（0 = 自动）。沿用库的列数偏好——网格密度属全局审美设置，不按页拆分。
    var portraitColumns by remember { mutableStateOf(prefs.libraryPortraitColumns) }
    var landscapeColumns by remember { mutableStateOf(prefs.libraryLandscapeColumns) }
    val columns = if (isLandscape) landscapeColumns else portraitColumns
    // U3: book-level display mode (independent from the series shelf).
    var mode by remember { mutableStateOf(LibraryDisplayMode.fromPref(prefs.bookDisplayMode)) }
    // SY: 书籍列表的排序 / 阅读状态筛选。偏好独立于库页（bookSort），
    // 仅按钮形式与库一致——共用一个三页对话框（ShelfOptionsMenu）。
    var bookSort by remember { mutableStateOf(BookSort.fromPref(prefs.bookSort)) }
    var readFilter by remember { mutableStateOf(ReadFilter.All) }
    var optionsOpen by remember { mutableStateOf(false) }
    // On a short phone the bottom resume panel and header can consume the whole
    // viewport. Keep them together in an independently scrollable side column.
    val shortLandscape = isLandscape && height < 480.dp && width >= 520.dp
    val split = shortLandscape || (isTabletUi() && isLandscape && width >= 760.dp)
    val detailsWeight = if (shortLandscape) 0.40f else 0.33f
    val pinCounts = !split && width >= 480.dp && height >= 600.dp
    val shelfWidth = if (split) width * (1f - detailsWeight) else width
    // Fixed column preferences can come from a wider device. Keep each download target 48 dp.
    val maxColumns = ((shelfWidth - 16.dp) / 62.dp).toInt().coerceAtLeast(1)

    val loadScope = rememberCoroutineScope()
    val journal = remember(context) { ProgressJournal(context.applicationContext) }
    val downloadStore = remember(client) { KomgaDownloadStore(context.applicationContext, client.readerScope) }
    var stored by remember(client, seriesId) { mutableStateOf<Map<String, DownloadUiState>?>(null) }
    val pending = remember(client) { androidx.compose.runtime.mutableStateMapOf<String, DownloadUiState>() }
    var replacement by remember(client, seriesId) { mutableStateOf<Pair<String, KomgaDownloadEntry>?>(null) }
    fun downloadState(id: String) = pending[id] ?: stored?.get(id)

    var refreshRevision by remember(client, seriesId) { androidx.compose.runtime.mutableIntStateOf(0) }
    // The complete directory belongs to the account and series. A filter never needs a request.
    var appliedSort by remember(client, seriesId) { mutableStateOf(bookSort) }
    var directory by remember(client, seriesId) {
        mutableStateOf<SeriesDirectory?>(null)
    }
    var error by remember(client, seriesId, bookSort) { mutableStateOf<Int?>(null) }
    fun refresh() { refreshRevision++ }

    LaunchedEffect(client, seriesId, bookSort, refreshRevision) {
        error = null
        try {
            refreshSeriesDirectory(
                client, seriesId, bookSort.komgaSort, null, directory,
                project = { entries ->
                    withContext(Dispatchers.IO) {
                        projectSeriesProgress(entries, client::bookUrl, journal::read) { urls ->
                            Injekt.get<HistoryRepository>().readTimesForChapters(KomgaSource.ID, urls)
                        }
                    }
                },
                publish = { directory = it },
            )
            if (appliedSort != bookSort) {
                appliedSort = bookSort
                prefs.bookSort = bookSort.toPref()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (ex: Exception) {
            error = listFailureMessage(ex)
        }
    }

    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, client, seriesId) {
        var wasPaused = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> wasPaused = true
                Lifecycle.Event.ON_RESUME -> if (wasPaused) {
                    wasPaused = false
                    refresh()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val series = directory?.series
    val allBooks = directory?.books.orEmpty()
    val books = remember(allBooks, readFilter) { allBooks.byReadingStatus(readFilter) }
    val shelf = remember(books) { seriesShelfSummary(books) }
    val nextBook = shelf.target
    val marker = when {
        nextBook == null -> null
        (nextBook.readProgress?.page ?: 0) > 0 -> composeStringResource(R.string.series_detail_current)
        shelf.read > 0 -> composeStringResource(R.string.ui_next_volume)
        else -> composeStringResource(R.string.series_detail_first)
    }
    val authors = series?.metadata?.authors.orEmpty().ifEmpty { books.firstOrNull()?.metadata?.authors.orEmpty() }
    val hasDetails = authors.isNotEmpty() || series?.metadata?.let {
        it.genres.isNotEmpty() || it.tags.isNotEmpty() || !it.summary.isNullOrBlank()
    } == true
    val hasHeader = !split && (!pinCounts || hasDetails)

    LaunchedEffect(allBooks, refreshRevision, client) {
        if (directory == null) return@LaunchedEffect
        val before = stored
        val downloaded = withContext(Dispatchers.IO) {
            allBooks.associate { book ->
                book.id to downloadStore.downloadState(downloadStore.getStatus(book.id))
            }
        }
        // A transfer can finish while a slow storage provider is being queried.
        val completed = stored.orEmpty().filter { (id, status) -> id in downloaded && before?.get(id) != status }
        stored = downloaded + completed
    }

    // Change the chrome and the selection in the same composition. A one-frame
    // full-width grid can otherwise snap the restored anchor to another row.
    val selection = key(seriesId, bookSort, readFilter) { rememberBatchSelection(client) }
    val shelfInSelection = selection.active

    // Keep the shelf position while a refresh runs in the background.
    val bookListState = rememberLazyListState()
    val bookGridState = rememberLazyGridState()

    var opening by remember { mutableStateOf(false) }
    fun openBook(bookId: String) {
        if (opening) return
        opening = true
        loadScope.launch {
            try {
                KomgaReaderLauncher.open(context, client, bookId, books.firstOrNull { it.id == bookId }, series)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                context.toast(resources.getString(R.string.dashboard_open_error))
            } finally {
                opening = false
            }
        }
    }

    val resume: @Composable () -> Unit = {
        if (!shelfInSelection && nextBook != null && series != null) {
            val targetUrl = client.bookUrl(nextBook.id)
            val status by key(targetUrl) {
                remember { journal.observeSyncStatus(setOf(targetUrl)) }.collectAsState(initial = emptyMap())
            }
            SeriesResumeActions(
                shelf = shelf,
                seriesTitle = KomgaTitles.series(series),
                download = downloadState(nextBook.id),
                sync = status[targetUrl],
                opening = opening,
                onLocate = {
                    val index = shelf.targetIndex(hasHeader)
                    if (index != null) {
                        loadScope.launch {
                            if (mode == LibraryDisplayMode.List) bookListState.scrollToItem(index)
                            else bookGridState.scrollToItem(index)
                        }
                    }
                },
                onOpen = { openBook(nextBook.id) },
            )
        }
    }

    Scaffold(
        topBar = {
            if (!shelfInSelection || height >= 480.dp) TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                // Komiho: 顶栏标题同样尊重「显示系列标题」开关（关闭时显示原始文件夹名）。
                title = {
                    ShelfSeriesTitle(
                        series?.let { KomgaTitles.series(it) } ?: stringResource(MR.strings.label_series),
                        style = androidx.compose.material3.LocalTextStyle.current,
                    )
                },
                actions = {
                    if (error != null && directory != null) {
                        androidx.compose.material3.TextButton(onClick = ::refresh) {
                            val failure = if (bookSort != appliedSort) R.string.series_sort_failed else R.string.load_failed_short
                            Text("${composeStringResource(failure)} · ${composeStringResource(R.string.retry)}")
                        }
                    }
                    if (series != null) {
                        // SY: 与库页同款的三合一菜单（阅读状态 / 排序 / 显示模式）。
                        IconButton(onClick = { optionsOpen = true }) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = composeStringResource(R.string.cd_display_options),
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!split && !shelfInSelection && nextBook != null) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Box(Modifier.padding(horizontal = 12.dp)) { resume() }
                    }
                }
            }
        },
    ) { padding ->
        when {
            directory == null && error == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (EinkMotion.isAnimationOff) {
                    Text(composeStringResource(R.string.ui_series_loading))
                } else {
                    CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = false)
                }
            }
            directory == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    error?.let { Text(composeStringResource(it), color = MaterialTheme.colorScheme.error) }
                    androidx.compose.material3.TextButton(onClick = ::refresh) { Text(composeStringResource(R.string.retry)) }
                }
            }
            series != null -> {
                val s = series
                val downloader = remember(client) { KomgaBookDownloader(client, downloadStore) }
                fun transfer(bookId: String, previous: KomgaDownloadEntry?) {
                    val book = books.firstOrNull { it.id == bookId } ?: return
                    if (bookId in pending) return
                    pending[bookId] = DownloadUiState.QUEUED
                    loadScope.launch {
                        try {
                            downloader.downloadBook(
                                bookId, s.name, s.id,
                                bookName = book.name,
                                number = book.number ?: 0,
                                coverUrl = client.seriesThumbnailUrl(s.id),
                                replacing = previous,
                            ).collect { event ->
                                when (event) {
                                    is KomgaDownloadEvent.Progress -> pending[bookId] = DownloadUiState.DOWNLOADING
                                    is KomgaDownloadEvent.Completed -> context.toast(resources.getString(R.string.download_complete))
                                    is KomgaDownloadEvent.Error -> android.widget.Toast.makeText(
                                        context, resources.getString(R.string.download_failed, resources.getString(event.reason)),
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                    else -> Unit
                                }
                            }
                            val state = withContext(Dispatchers.IO) {
                                downloadStore.downloadState(downloadStore.getStatus(bookId))
                            }
                            stored = stored.orEmpty() + (bookId to state)
                        } finally {
                            pending.remove(bookId)
                        }
                    }
                }

                fun startDownload(bookId: String) {
                    val state = downloadState(bookId)
                    if (state == DownloadUiState.UNAVAILABLE) {
                        downloadStore.getStatus(bookId)?.takeIf { it.status == "completed" }?.let {
                            replacement = bookId to it
                        }
                    } else if (canStartDownload(state)) {
                        transfer(bookId, null)
                    }
                }
                replacement?.let { (id, entry) ->
                    val book = books.firstOrNull { it.id == id }
                    ConfirmDownloadAgain(
                        title = book?.name ?: entry.bookName,
                        enabled = book != null && id !in pending,
                        onDismiss = { replacement = null },
                        onConfirm = {
                            replacement = null
                            transfer(id, entry)
                        },
                    )
                }

                val onChipClick: (String, String) -> Unit = { type, value ->
                    // Komga WebUI parity: tap a tag/author → open the Library filtered by it.
                    val intent = android.content.Intent(context, KomgaMainActivity::class.java)
                        .putExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT, client.readerScope)
                        .putExtra("filterType", type)
                        .putExtra("filterValue", value)
                    context.startActivity(intent)
                }

                val counts: @Composable () -> Unit = {
                    SeriesCounts(client, s, shelf, readFilter)
                }
                val details: @Composable () -> Unit = {
                    SeriesDetails(s, authors, onChipClick)
                }
                val header: (@Composable () -> Unit)? = if (!hasHeader) null else {
                    {
                        if (!shelfInSelection || width >= 480.dp) Column {
                            if (!pinCounts) counts()
                            details()
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
                Row(Modifier.fillMaxSize().padding(padding)) {
                    if (split && !(shortLandscape && shelfInSelection)) {
                        Column(
                            Modifier
                                .weight(detailsWeight)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp),
                        ) {
                            if (!shelfInSelection && nextBook != null) {
                                resume()
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.height(12.dp))
                            }
                            counts()
                            details()
                        }
                    }
                    Column(Modifier.weight(if (split) 1f - detailsWeight else 1f)) {
                        if (pinCounts) {
                            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { counts() }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        }
                        BookShelf(
                            client = client,
                            books = books,
                            seriesContext = KomgaTitles.series(s),
                            mode = mode,
                            columns = columns.coerceAtMost(maxColumns),
                            listState = bookListState,
                            gridState = bookGridState,
                            header = header,
                            onBookClick = ::openBook,
                            onDataChanged = ::refresh,
                            showDownload = true,
                            downloadState = ::downloadState,
                            onDownloadClick = ::startDownload,
                            markerFor = { id -> marker.takeIf { id == nextBook?.id } },
                            selection = selection,
                        )
                    }
                }
            }
        }
    }

    ShelfOptionsMenu(
        expanded = optionsOpen,
        onDismiss = { optionsOpen = false },
        displayMode = mode,
        onDisplayModeChange = {
            mode = it
            prefs.bookDisplayMode = it.prefValue
        },
        columns = columns,
        onColumnChange = { newColumns ->
            if (isLandscape) {
                landscapeColumns = newColumns
                prefs.libraryLandscapeColumns = newColumns
            } else {
                portraitColumns = newColumns
                prefs.libraryPortraitColumns = newColumns
            }
        },
        sortOptions = BookSortBy.entries.map {
            SortOptionUi(it.labelText(), it.prefKey, it.defaultDescending)
        },
        currentSortKey = if (error == null) bookSort.sortBy.prefKey else appliedSort.sortBy.prefKey,
        sortDescending = if (error == null) bookSort.descending else appliedSort.descending,
        onSortChange = { key, desc ->
            val next = BookSort(BookSortBy.fromPrefKey(key), desc)
            if (next == bookSort) refresh() else bookSort = next
        },
        readFilter = readFilter,
        onReadFilterChange = { readFilter = it },
    )
}

/**
 * Komga 系列状态英文枚举 → 中文展示。未知值原样返回，避免服务端新增枚举时显示空白。
 */
@Composable
private fun komgaSeriesStatusLabel(raw: String): String = when (raw.uppercase()) {
    "ONGOING" -> stringResource(MR.strings.komga_status_ongoing)
    "ENDED" -> stringResource(MR.strings.komga_status_ended)
    "ABANDONED" -> stringResource(MR.strings.komga_status_abandoned)
    "HIATUS" -> stringResource(MR.strings.komga_status_hiatus)
    else -> raw
}

@Composable
private fun SeriesCounts(
    client: KomgaApiClient,
    series: SeriesDto,
    shelf: SeriesShelfSummary,
    readFilter: ReadFilter,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        KomgaCover(
            client = client,
            url = client.seriesThumbnailUrl(series.id),
            modifier = Modifier.width(42.dp).height(56.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val status = series.metadata.status?.takeIf { it.isNotBlank() }?.let { komgaSeriesStatusLabel(it) }
            val filter = if (readFilter == ReadFilter.All) null else readFilter.labelText()
            val total = composeStringResource(R.string.series_detail_total, shelf.total)
            Text(
                listOfNotNull(filter, total, status).joinToString(" · "),
                modifier = Modifier.semantics { heading() }.padding(bottom = 2.dp),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (shelf.total == 0) composeStringResource(R.string.ui_series_empty)
                else composeStringResource(R.string.series_detail_counts, shelf.read, shelf.inProgress, shelf.unread),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SeriesDetails(
    series: SeriesDto,
    authors: List<AuthorDto>,
    onChipClick: (String, String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        if (authors.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            AuthorChips(authors) { name, role ->
                // Komga author filter expects "name,role" format.
                val value = if (role.isNullOrBlank()) name else "$name,$role"
                onChipClick("author", value)
            }
        }
        // Genre + tag chips. Komga exposes genres and tags as SEPARATE filter
        // facets (genre / tag query params), so we emit them with distinct types
        // — tapping a genre filters by genre, a tag by tag. Both jump to the
        // Library filtered cross-library (Komga WebUI / Komelia parity).
        if (series.metadata.genres.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FilterChipRow(series.metadata.genres.take(12)) { onChipClick("genre", it) }
        }
        if (series.metadata.tags.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FilterChipRow(series.metadata.tags.take(12)) { onChipClick("tag", it) }
        }
        val summary = series.metadata.summary
        if (summary?.isNotBlank() == true) {
            Spacer(Modifier.height(14.dp))
            ExpandableSummary(text = summary)
        }
    }
}

@Composable
private fun ExpandableSummary(
    text: String,
    collapsedMaxLines: Int = 3,
) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            maxLines = if (expanded) Int.MAX_VALUE else collapsedMaxLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result: TextLayoutResult ->
                val exceedsCollapsed = result.lineCount > collapsedMaxLines
                overflow = exceedsCollapsed || result.hasVisualOverflow
            },
            modifier = Modifier.clickable(enabled = overflow) { expanded = !expanded },
        )
        if (overflow) {
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (expanded) stringResource(MR.strings.action_collapse) else stringResource(MR.strings.action_expand),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AuthorChips(
    authors: List<AuthorDto>,
    onAuthorClick: (String, String?) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        authors.take(6).forEach { author ->
            val role = author.role?.takeIf { it.isNotBlank() }?.let { "$it: " } ?: ""
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onAuthorClick(author.name, author.role) },
            ) {
                Text(
                    text = "$role${author.name}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                )
            }
        }
    }
}

/** Reusable row of clickable filter chips (genres / tags) used on the series detail page. */
@Composable
private fun FilterChipRow(
    items: List<String>,
    onChipClick: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceVariant,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { onChipClick(item) },
            ) {
                Text(
                    text = item,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
                )
            }
        }
    }
}
