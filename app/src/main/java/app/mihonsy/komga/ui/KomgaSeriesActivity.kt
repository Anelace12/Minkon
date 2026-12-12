package app.mihonsy.komga.ui

import eu.kanade.tachiyomi.R
import android.content.res.Configuration
import androidx.compose.ui.res.stringResource as composeStringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.core.common.i18n.stringResource as ctxStringRes
import eu.kanade.tachiyomi.util.system.toast
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.data.model.ReadProgressDto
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
import app.mihonsy.komga.data.download.DownloadUiState
import app.mihonsy.komga.data.download.KomgaDownloadEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.BookDto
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seriesId = intent.getStringExtra("seriesId").orEmpty()
        val searchAccount = intent.getStringExtra(EXTRA_SEARCH_ACCOUNT)
        val connection = searchAccount?.let { account ->
            KomgaPreferences(applicationContext).connections().firstOrNull { it.readerScope() == account }
        }
        if (searchAccount != null && connection == null) {
            android.widget.Toast.makeText(this, R.string.load_failed_short, android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        setContent {
            KomihoTheme {
                // Komiho: 二级页面复用主界面的 rail（平板 AUTO/左/右 时），不再「全屏无导航」。
                val navPrefs = remember { KomgaPreferences(applicationContext) }
                KomgaSecondaryNavHost(navPrefs) { modifier -> KomgaSeriesScreen(seriesId, modifier, connection) }
            }
        }
    }
}

@Composable
private fun KomgaSeriesScreen(seriesId: String, modifier: Modifier, connection: KomgaConnection?) {
    val context = LocalContext.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }
    val client = remember(connection) { KomgaApiClient(connection ?: prefs.connection()) }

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
    // 平板 / 手机布局分支：与 MihonSY 一致，smallestScreenWidthDp ≥ 阈值即平板。
    // 手机：整页随书籍一起滚动；平板：左简介（固定可滚）/ 右书籍分栏。
    val isTablet = isTabletUi()

    val loadScope = rememberCoroutineScope()
    val journal = remember(context) { ProgressJournal(context.applicationContext) }
    val downloadStore = remember(client) { KomgaDownloadStore(context.applicationContext, client.readerScope) }
    var stored by remember(client, seriesId) { mutableStateOf(emptySet<String>()) }
    val downloadStates = remember(client) { mutableStateOf<Map<String, DownloadUiState>>(emptyMap()) }
    fun downloadState(id: String) = downloadStates.value[id]
        ?: if (id in stored) DownloadUiState.DOWNLOADED else DownloadUiState.NONE

    var refreshRevision by remember(client, seriesId) { androidx.compose.runtime.mutableIntStateOf(0) }
    var directory by remember(client, seriesId, bookSort, readFilter) {
        mutableStateOf<Pair<SeriesDto, List<BookDto>>?>(null)
    }
    var error by remember(client, seriesId, bookSort, readFilter) { mutableStateOf<String?>(null) }
    fun refresh() { refreshRevision++ }

    LaunchedEffect(client, seriesId, bookSort, readFilter, refreshRevision) {
        error = null
        try {
            val detail = client.getSeriesDetail(seriesId)
            val entries = fetchSeriesBookDirectory(client, seriesId, bookSort.komgaSort, readFilter.komgaValue)
            // Match the reader's local-first position without writing the projection back to Komga.
            directory = detail to withContext(Dispatchers.IO) {
                entries.map { book ->
                    val saved = journal.read(client.bookUrl(book.id))
                    val local = saved.pending ?: saved.baseline ?: return@map book
                    val server = book.readProgress
                    if (local.page <= 0 && !local.completed) book else book.copy(
                        readProgress = (server ?: ReadProgressDto()).copy(page = local.page, completed = local.completed),
                    )
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (ex: Exception) {
            error = ex.localizedMessage ?: context.getString(R.string.load_failed_short)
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

    val series = directory?.first
    val books = directory?.second.orEmpty()
    val nextBook = remember(books) { seriesResumeBook(books) }
    LaunchedEffect(books, refreshRevision, client) {
        val downloaded = withContext(Dispatchers.IO) {
            books.mapNotNullTo(mutableSetOf()) { book ->
                book.id.takeIf { downloadStore.isDownloaded(it) }
            }
        }
        stored = downloaded
    }

    var shelfInSelection by remember { mutableStateOf(false) }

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
                context.toast(context.ctxStringRes(MR.strings.open_reader_failed, error.message.orEmpty()))
            } finally {
                opening = false
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                // Komiho: 顶栏标题同样尊重「显示系列标题」开关（关闭时显示原始文件夹名）。
                title = {
                    Text(
                        series?.let { KomgaTitles.series(it) } ?: stringResource(MR.strings.label_series),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (error != null && directory != null) {
                        androidx.compose.material3.TextButton(onClick = ::refresh) {
                            Text("${composeStringResource(R.string.load_failed_short)} · ${composeStringResource(R.string.retry)}")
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
            if (!shelfInSelection && nextBook != null) {
                val progress = nextBook.readProgress
                val action = when {
                    opening -> R.string.loading_opening
                    (progress?.page ?: 0) > 0 -> R.string.dashboard_resume
                    books.any { it.readProgress?.completed == true } -> R.string.ui_next_volume
                    else -> R.string.ui_start_series
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    nextBook.titledWithNumber(series?.let { KomgaTitles.series(it) }),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val label = bookProgressLabel(nextBook)
                                val downloaded = downloadState(nextBook.id) == DownloadUiState.DOWNLOADED
                                Text(
                                    if (downloaded) "$label · ${stringResource(MR.strings.desc_downloaded)}" else label,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            TextButton(
                                modifier = Modifier.heightIn(min = 48.dp),
                                onClick = {
                                    // Both layouts have one full-width header preceding the books.
                                    val index = books.indexOfFirst { it.id == nextBook.id } + 1
                                    loadScope.launch {
                                        if (mode == LibraryDisplayMode.List) bookListState.scrollToItem(index)
                                        else bookGridState.scrollToItem(index)
                                    }
                                },
                            ) { Text(composeStringResource(R.string.ui_locate_volume)) }
                            Button(
                                modifier = Modifier.heightIn(min = 48.dp),
                                enabled = !opening,
                                onClick = { openBook(nextBook.id) },
                            ) { Text(composeStringResource(action)) }
                        }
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
                    Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)
                    androidx.compose.material3.TextButton(onClick = ::refresh) { Text(composeStringResource(R.string.retry)) }
                }
            }
            series != null -> {
                val s = series
                val downloader = remember(client) { KomgaBookDownloader(client, downloadStore) }
                fun startDownload(bookId: String) {
                    val book = books.firstOrNull { it.id == bookId }
                    if (downloadState(bookId) !in setOf(DownloadUiState.NONE, DownloadUiState.ERROR)) return
                    downloadStates.value = downloadStates.value + (bookId to DownloadUiState.QUEUED)
                    loadScope.launch {
                        downloader.downloadBook(
                            bookId,
                            s.name,
                            s.id,
                            bookName = book?.name ?: "",
                            number = book?.number ?: 0,
                            coverUrl = client.seriesThumbnailUrl(s.id),
                        ).collect { ev ->
                            val cur = downloadStates.value.toMutableMap()
                            when (ev) {
                                is KomgaDownloadEvent.Queued -> cur[ev.bookId] = DownloadUiState.QUEUED
                                is KomgaDownloadEvent.Progress -> cur[ev.bookId] = DownloadUiState.DOWNLOADING
                                is KomgaDownloadEvent.Completed -> {
                                    cur[ev.bookId] = DownloadUiState.DOWNLOADED
                                    android.widget.Toast.makeText(
                                        context,
                                        context.getString(R.string.download_complete),
                                        android.widget.Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                is KomgaDownloadEvent.Error -> {
                                    cur[ev.bookId] = DownloadUiState.ERROR
                                    android.widget.Toast.makeText(
                                        context,
                                        context.getString(R.string.download_failed, ev.message),
                                        android.widget.Toast.LENGTH_LONG,
                                    ).show()
                                }
                                is KomgaDownloadEvent.Canceled -> cur.remove(ev.bookId)
                            }
                            downloadStates.value = cur
                        }
                    }
                }

                val onChipClick: (String, String) -> Unit = { type, value ->
                    // Komga WebUI parity: tap a tag/author → open the Library filtered by it.
                    val intent = android.content.Intent(context, KomgaMainActivity::class.java)
                        .putExtra("filterType", type)
                        .putExtra("filterValue", value)
                    context.startActivity(intent)
                }

                // 手机：整页随书籍一起滚动（简介作为书架列表首个 item）；
                // 平板：左侧固定简介区（自身可滚）/ 右侧书籍滚动，分栏。
                if (isTablet) {
                    Row(Modifier.fillMaxSize().padding(padding)) {
                        Column(
                            Modifier
                                .weight(0.38f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp),
                        ) {
                            SeriesDetailHeader(
                                client = client,
                                series = s,
                                books = books,
                                onChipClick = onChipClick,
                            )
                        }
                        Box(Modifier.weight(0.62f)) {
                            BookShelf(
                                client = client,
                                books = books,
                                seriesContext = KomgaTitles.series(s),
                                mode = mode,
                                columns = columns,
                                listState = bookListState,
                                gridState = bookGridState,
                            header = {
                                Column {
                                    Text(
                                        text = if (books.isEmpty()) composeStringResource(R.string.ui_series_empty) else stringResource(MR.strings.books_header, books.size),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                }
                            },
                                onBookClick = { openBook(it) },
                                onDataChanged = ::refresh,
                                showDownload = true,
                                downloadState = ::downloadState,
                                onDownloadClick = { startDownload(it) },
                                onSelectionModeChange = { shelfInSelection = it },
                            )
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        BookShelf(
                            client = client,
                            books = books,
                            seriesContext = KomgaTitles.series(s),
                            mode = mode,
                            columns = columns,
                            listState = bookListState,
                            gridState = bookGridState,
                            header = {
                                Column {
                                    SeriesDetailHeader(
                                        client = client,
                                        series = s,
                                        books = books,
                                        onChipClick = onChipClick,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = if (books.isEmpty()) composeStringResource(R.string.ui_series_empty) else stringResource(MR.strings.books_header, books.size),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            },
                            onBookClick = { openBook(it) },
                            onDataChanged = ::refresh,
                            showDownload = true,
                            downloadState = ::downloadState,
                            onDownloadClick = { startDownload(it) },
                            onSelectionModeChange = { shelfInSelection = it },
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
        currentSortKey = bookSort.sortBy.prefKey,
        sortDescending = bookSort.descending,
        onSortChange = { key, desc ->
            val next = BookSort(BookSortBy.fromPrefKey(key), desc)
            bookSort = next
            prefs.bookSort = next.toPref()
        },
        readFilter = readFilter,
        onReadFilterChange = { readFilter = it },
    )
}

/**
 * 系列详情头部（封面/作者/状态/标签/简介 + 书籍标题）。
 * 手机端作为书架列表首个 item 一起滚动；平板端放在固定左栏（自身可滚）。
 */
@Composable
private fun SeriesDetailHeader(
    client: KomgaApiClient,
    series: SeriesDto,
    books: List<BookDto>,
    onChipClick: (String, String) -> Unit = { _, _ -> },
) {
    SeriesHeader(client = client, series = series, books = books, onChipClick = onChipClick)
    Spacer(Modifier.height(16.dp))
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
private fun SeriesHeader(
    client: KomgaApiClient,
    series: SeriesDto,
    books: List<BookDto>,
    onChipClick: (String, String) -> Unit = { _, _ -> },
) {
    // Authors come from the first book's metadata (Komga series endpoint doesn't
    // include authors), so we fall back to book metadata.
    val authors = series.metadata.authors.ifEmpty {
        books.firstOrNull()?.metadata?.authors.orEmpty()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth()) {
            KomgaCover(
                client = client,
                url = client.seriesThumbnailUrl(series.id),
                modifier = Modifier.width(90.dp).height(120.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    composeStringResource(R.string.series_books_summary, series.booksCount, series.booksReadCount, series.booksUnreadCount),
                    modifier = Modifier.semantics { heading() }.padding(bottom = 6.dp),
                    style = MaterialTheme.typography.titleSmall,
                )
                if (authors.isNotEmpty()) {
                    AuthorChips(authors) { name, role ->
                        // Komga author filter expects "name,role" format.
                        val value = if (role.isNullOrBlank()) name else "$name,$role"
                        onChipClick("author", value)
                    }
                }
                val status = series.metadata.status?.let { komgaSeriesStatusLabel(it) }
                if (!status.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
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
