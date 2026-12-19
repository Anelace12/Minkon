package app.mihonsy.komga.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.RemoveDone
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import app.mihonsy.komga.data.download.DownloadUiState
import app.mihonsy.komga.data.sync.Position
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import eu.kanade.tachiyomi.util.system.EinkMotion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource as composeStringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R
import eu.kanade.presentation.components.TabbedDialog
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.components.SortItem
import androidx.annotation.StringRes
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.foundation.verticalScroll

// 划动选择命中检测已移除（长按圈选废弃）。

/**
 * Shared shelf rendering for every page that lists series or books.
 * One display mode (LibraryDisplayMode from KomgaPreferences) drives
 * every page, so the app looks identical everywhere:
 *  - CompactGrid / ComfortableGrid → adaptive LazyVerticalGrid
 *  - List → LazyColumn of row cards
 */

// SY --> Komiho：书架工具菜单（阅读状态 / 排序 / 显示模式）。
//
// 原先只存在于 KomgaMainActivity（private），系列详情页无法复用。现抽到本文件供
// 库页（系列级）与系列详情（书籍级）共用同一个三页对话框；两者的排序字段不同
// （库=LibrarySortBy，书籍=BookSortBy），故把排序项参数化成 [SortOptionUi]。
// 偏好各自独立存储（详见 KomgaPreferences.bookSort / bookDisplayMode）。

/** 阅读状态筛选；[komgaValue] 直接作为 Komga 的 read_status 查询参数。 */
enum class ReadFilter(@StringRes val labelRes: Int, val komgaValue: String?) {
    All(R.string.filter_all, null),
    Unread(R.string.filter_unread, "UNREAD"),
    InProgress(R.string.filter_in_progress, "IN_PROGRESS"),
    Read(R.string.filter_read, "READ"),
    ;

    @Composable
    fun labelText(): String = composeStringResource(labelRes)
}

/** 书籍（系列详情）可排序字段。komgaField 传给 Komga 的 sort 参数，由服务端排序。 */
enum class BookSortBy(
    @StringRes val labelRes: Int,
    val prefKey: String,
    val komgaField: String,
    val defaultDescending: Boolean,
) {
    Number(R.string.sort_book_number, "number", "metadata.numberSort", false),
    Name(R.string.sort_name, "name", "name", false),
    DateAdded(R.string.sort_date_added, "dateAdded", "createdDate", true),
    DateRead(R.string.sort_date_read, "dateRead", "readDate", true),
    ;

    @Composable
    fun labelText(): String = composeStringResource(labelRes)

    companion object {
        fun fromPrefKey(v: String): BookSortBy = entries.find { it.prefKey == v } ?: Number
    }
}

/** 书籍排序状态（字段 + 方向），与 pref 字符串 "key,asc|desc" 互转。 */
data class BookSort(val sortBy: BookSortBy, val descending: Boolean = sortBy.defaultDescending) {
    val komgaSort: String get() = "${sortBy.komgaField},${if (descending) "desc" else "asc"}"

    fun toPref(): String = "${sortBy.prefKey},${if (descending) "desc" else "asc"}"

    companion object {
        fun fromPref(v: String): BookSort {
            val key = v.substringBefore(',')
            val desc = v.substringAfter(',', "asc").equals("desc", ignoreCase = true)
            return BookSort(BookSortBy.fromPrefKey(key), desc)
        }
    }
}

/** 菜单里一页排序项的通用描述（库与书籍各自映射自己的枚举）。 */
data class SortOptionUi(val label: String, val key: String, val defaultDescending: Boolean)

/**
 * 三页工具菜单：阅读状态 / 排序 / 显示模式（+ 每行列数）。
 * 库页与系列详情页共用；排序项由调用方传入，因此两者的排序字段可以不同。
 */
@Composable
fun ShelfOptionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    displayMode: LibraryDisplayMode,
    onDisplayModeChange: (LibraryDisplayMode) -> Unit,
    columns: Int,
    onColumnChange: (Int) -> Unit,
    sortOptions: List<SortOptionUi>,
    currentSortKey: String,
    sortDescending: Boolean,
    onSortChange: (key: String, descending: Boolean) -> Unit,
    readFilter: ReadFilter,
    onReadFilterChange: (ReadFilter) -> Unit,
) {
    if (!expanded) return

    val tabTitles = listOf(
        composeStringResource(R.string.read_status_header),
        composeStringResource(R.string.sort_header),
        composeStringResource(R.string.display_mode_header),
    )

    TabbedDialog(
        onDismissRequest = onDismiss,
        tabTitles = tabTitles,
    ) { page ->
        Column(
            modifier = Modifier
                .padding(vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            when (page) {
                0 -> {
                    ReadFilter.entries.forEach { f ->
                        CheckboxItem(
                            label = f.labelText(),
                            checked = readFilter == f,
                            onClick = { onReadFilterChange(f) },
                        )
                    }
                }
                1 -> {
                    sortOptions.forEach { opt ->
                        SortItem(
                            label = opt.label,
                            sortDescending = if (currentSortKey == opt.key) sortDescending else null,
                            onClick = {
                                onSortChange(
                                    opt.key,
                                    if (currentSortKey == opt.key) !sortDescending else opt.defaultDescending,
                                )
                            },
                        )
                    }
                }
                2 -> {
                    Text(
                        text = composeStringResource(R.string.display_mode_header),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LibraryDisplayMode.entries.forEach { m ->
                            FilterChip(
                                selected = displayMode == m,
                                onClick = { onDisplayModeChange(m) },
                                label = { Text(m.labelText()) },
                            )
                        }
                    }
                    if (displayMode != LibraryDisplayMode.List) {
                        SliderItem(
                            value = columns,
                            valueRange = 0..10,
                            label = composeStringResource(R.string.pref_library_columns),
                            valueString = if (columns > 0) {
                                columns.toString()
                            } else {
                                composeStringResource(R.string.label_auto)
                            },
                            onChange = onColumnChange,
                        )
                    }
                }
            }
        }
    }
}
// SY <--

@Composable
internal fun ShelfDisplayOptions(onOpen: () -> Unit) {
    IconButton(onClick = onOpen) {
        Icon(Icons.Filled.Tune, contentDescription = composeStringResource(R.string.cd_display_options))
    }
}

/** Unified series shelf (grid or list rows). columns: 0 = auto-adaptive. */
@Composable
fun SeriesShelf(
    client: KomgaApiClient,
    series: List<SeriesDto>,
    mode: LibraryDisplayMode,
    columns: Int = 0,
    onSeriesLongClick: ((String) -> Unit)? = null,
    // Komiho: 滚动状态由调用方持有 —— 列表在「加载中 → 有数据」之间会离开组合，
    // 状态建在内部就会连同位置一起丢掉（从阅读器返回永远回到顶部）。
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyGridState = rememberLazyGridState(),
    onSeriesClick: (String) -> Unit,
) {
    if (mode == LibraryDisplayMode.List) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(series, key = { it.id }) { s ->
                LibrarySeriesListRow(
                    client = client,
                    series = s,
                    onClick = { onSeriesClick(s.id) },
                    onLongClick = onSeriesLongClick?.let { cb -> { cb(s.id) } },
                    onLongClickLabel = if (onSeriesLongClick != null) composeStringResource(R.string.remove_from_collection) else null,
                )
            }
        }
    } else {
        // The display mode drives BOTH the auto column density AND the grid
        // spacing, so 紧凑网格 / 松散网格 always has a visible effect — even
        // with a fixed column count (where the Adaptive min size is ignored).
        val isCompact = mode == LibraryDisplayMode.CompactGrid
        // 松散网格用 128.dp：手机窄屏至少 2 列（168.dp 窄屏只够 1 列）。
        val minSize = if (isCompact) 96.dp else 128.dp
        val hSpace = if (isCompact) 4.dp else 8.dp
        val vSpace = if (isCompact) 6.dp else 12.dp
        val cells = if (columns > 0) GridCells.Fixed(columns) else GridCells.Adaptive(minSize = minSize)
        LazyVerticalGrid(
            state = gridState,
            columns = cells,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(hSpace),
            verticalArrangement = Arrangement.spacedBy(vSpace),
            modifier = Modifier.fillMaxSize(),
        ) {
            gridItems(series, key = { it.id }) { s ->
                LibrarySeriesCard(
                    client = client,
                    series = s,
                    separateEdition = true,
                    onClick = { onSeriesClick(s.id) },
                    onLongClick = onSeriesLongClick?.let { cb -> { cb(s.id) } },
                    onLongClickLabel = if (onSeriesLongClick != null) composeStringResource(R.string.remove_from_collection) else null,
                )
            }
        }
    }
}

/**
 * Unified book shelf with Mihon-style multi-select.
 *
 * - Short tap: open the book (or toggle selection if already in selection mode).
 * - Long press: enter selection mode (or toggle the pressed book).
 * - Selection toolbar (mihon library style) appears above the grid:
 *   "已选 N 项" + 标记已读 / 标记未读 / 加入阅读列表 / 取消.
 *
 * The "add to readlist" toolbar button opens a Mihon-style dialog that lets
 * the user either pick an existing readlist or type a new name to create one.
 */
@Composable
internal fun BookShelf(
    client: KomgaApiClient,
    books: List<BookDto>,
    seriesContext: String? = null,
    mode: LibraryDisplayMode,
    columns: Int = 0,
    onBookClick: (String) -> Unit,
    onBookLongClick: ((String) -> Unit)? = null,
    onDataChanged: () -> Unit = {},
    showDownload: Boolean = false,
    downloadState: (String) -> DownloadUiState? = { DownloadUiState.NONE },
    onDownloadClick: ((String) -> Unit)? = null,
    // Komiho: 滚动状态由调用方持有（同 [SeriesShelf]：避免「加载中」把列表移出组合时丢位置）。
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyGridState = rememberLazyGridState(),
    // 可选头部（如系列详情的简介区）：手机端作为列表首个 item 随书籍一起滚动。
    header: @Composable (() -> Unit)? = null,
    markerFor: (String) -> String? = { null },
    selection: BatchSelection = rememberBatchSelection(client),
    canEditSelection: () -> Boolean = { true },
    canSelectAll: Boolean = true,
) {
    val context = LocalContext.current
    val selectedIds = selection.ids
    val inSelection = selection.active
    val shortSelection = inSelection && LocalWindowInfo.current.containerDpSize.height < 480.dp
    val marking = selection.marking
    var picker by remember(client, selection) { mutableStateOf<ListPickerState?>(null) }
    val selectedBooks = remember(selectedIds, books) { books.filter { it.id in selectedIds } }
    val canSubmit = canEditSelection() && !marking && selectedBooks.isNotEmpty()

    BackHandler(inSelection) { selection.close() }

    fun performBatchUpdate(completed: Boolean) {
        if (!canEditSelection()) return
        val targets = selectedBooks.associate { book ->
            book.id to if (completed) Position(book.media.pagesCount.coerceAtLeast(1), true) else Position()
        }
        selection.mark(targets.keys, onDataChanged, titleFor = { id ->
            val book = selectedBooks.first { it.id == id }
            val title = book.titledWithNumber(seriesContext ?: book.seriesTitle)
            val series = book.seriesTitle?.takeIf { seriesContext == null && it.isNotBlank() }
            listOfNotNull(title, series).joinToString(" · ")
        }) { id, stop ->
            val target = targets.getValue(id)
            markOutcome(mapOf(client.bookUrl(id) to target), stop = stop) {
                if (completed) client.updateReadProgress(id, target.page, true)
                else client.deleteReadProgress(id)
            }
        }
    }

    picker?.let { request ->
        ListPickerDialog(
            state = request,
            onDismiss = { picker = null },
            onAdded = {
                picker = null
                selection.close()
                onDataChanged()
            },
        )
    }

    Column(Modifier.fillMaxSize()) {
        // ── Mihon-style selection top bar: 取消 / 已选 N 项 / 全选 ──
        if (inSelection) {
            BatchSelectionBar(selection, selectedBooks.size, canSelectAll) { books.map { it.id }.toSet() }
        }

        val itemOnClick: (BookDto) -> Unit = { b ->
            if (!inSelection) onBookClick(b.id)
            else if (canEditSelection()) selection.toggle(b.id)
        }
        fun hold(book: BookDto) {
            if (!canEditSelection()) return
            if (!inSelection && onBookLongClick != null) onBookLongClick(book.id)
            else selection.toggle(book.id)
        }

        // A short landscape cannot fit the selection bars, series header and a row
        // of covers. Start the temporary list at the tapped volume; the grid keeps
        // its original position when the user dismisses selection.
        if (mode == LibraryDisplayMode.List || shortSelection) {
            val visibleList = if (shortSelection) {
                val start = remember { books.indexOfFirst { it.id in selectedIds }.coerceAtLeast(0) }
                rememberLazyListState(initialFirstVisibleItemIndex = start)
            } else listState
            LazyColumn(
                state = visibleList,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (inSelection) Modifier.weight(1f) else Modifier)
            ) {
                if (header != null && !shortSelection) item { header() }
                items(books, key = { it.id }) { b ->
                    BookShelfListRow(
                        client = client,
                        book = b,
                        seriesContext = seriesContext,
                        selected = b.id in selectedIds,
                        marker = markerFor(b.id),
                        selecting = inSelection,
                        onClick = { itemOnClick(b) },
                        onLongClickLabel = if (!inSelection && onBookLongClick != null) {
                            composeStringResource(R.string.confirm_remove_book_title)
                        } else null,
                        onLongClick = { hold(b) },
                        showDownload = showDownload && onDownloadClick != null,
                        downloadState = downloadState,
                        onDownloadClick = { onDownloadClick?.invoke(b.id) },
                    )
                }
            }
        } else {
            // Display mode drives density + spacing (see SeriesShelf above),
            // so the mode choice is always visible regardless of the slider.
            val isCompact = mode == LibraryDisplayMode.CompactGrid
            // 松散网格用 128.dp：手机窄屏至少 2 列（168.dp 窄屏只够 1 列）。
            val minSize = if (isCompact) 96.dp else 128.dp
            val hSpace = if (isCompact) 4.dp else 8.dp
            val vSpace = when {
                isCompact -> 6.dp
                showDownload -> 8.dp
                else -> 12.dp
            }
            val cells = if (columns > 0) GridCells.Fixed(columns) else GridCells.Adaptive(minSize = minSize)
            LazyVerticalGrid(
                state = gridState,
                columns = cells,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(hSpace),
                verticalArrangement = Arrangement.spacedBy(vSpace),
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (inSelection) Modifier.weight(1f) else Modifier)
            ) {
                if (header != null) item(span = { GridItemSpan(maxLineSpan) }) { header() }
                gridItems(books, key = { it.id }) { b ->
                    BookShelfCard(
                        client = client,
                        book = b,
                        seriesContext = seriesContext,
                        // Compact grid overlays the title on the cover; comfortable
                        // grid keeps the title below the cover.
                        titleInside = mode == LibraryDisplayMode.CompactGrid,
                        selected = b.id in selectedIds,
                        marker = markerFor(b.id),
                        selecting = inSelection,
                        onClick = { itemOnClick(b) },
                        onLongClickLabel = if (!inSelection && onBookLongClick != null) {
                            composeStringResource(R.string.confirm_remove_book_title)
                        } else null,
                        onLongClick = { hold(b) },
                        showDownload = showDownload && onDownloadClick != null,
                        downloadState = downloadState(b.id),
                        onDownloadClick = { onDownloadClick?.invoke(b.id) },
                    )
                }
            }
        }

        // ── Mihon-style selection bottom action bar: 阅读列表 / 已读 / 未读 ──
        if (inSelection) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 不再叠 navigationBars padding：本栏在 Scaffold 内容区内，底部已由
                        // 底栏（总高含系统导航栏 inset）顶开；再叠会留出等于导航栏高度的空白带。
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    SelectionActionItem(
                        enabled = canSubmit,
                        icon = Icons.Outlined.BookmarkAdd,
                        label = composeStringResource(R.string.add_to_readlist),
                        onClick = {
                            if (picker == null && canEditSelection() && !selection.marking && selection.ids == selectedIds) {
                                picker = ListPickerState(client, ListPickerAction.BooksToReadlist, selectedBooks.map { it.id })
                            }
                        },
                    )
                    SelectionActionItem(
                        enabled = canSubmit,
                        icon = Icons.Outlined.DoneAll,
                        label = composeStringResource(R.string.mark_read),
                        onClick = { performBatchUpdate(true) },
                    )
                    SelectionActionItem(
                        enabled = canSubmit,
                        icon = Icons.Outlined.RemoveDone,
                        label = composeStringResource(R.string.mark_unread),
                        onClick = { performBatchUpdate(false) },
                    )
                    if (onDownloadClick != null) {
                        val candidates = selectedBooks.filter { canStartDownload(downloadState(it.id)) }
                        val downloadStartedText = pluralStringResource(
                            R.plurals.download_started, candidates.size, candidates.size,
                        )
                        SelectionActionItem(
                            enabled = !marking && candidates.isNotEmpty(),
                            icon = Icons.Filled.Download,
                            label = if (candidates.isEmpty()) composeStringResource(R.string.download)
                            else composeStringResource(R.string.download_selected, candidates.size),
                            onClick = {
                                candidates.forEach { onDownloadClick(it.id) }
                                android.widget.Toast.makeText(
                                    context,
                                    downloadStartedText,
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                                selection.close()
                            },
                        )
                    }
                }
            }
        }
    }
}

internal fun canStartDownload(state: DownloadUiState?) =
    state == DownloadUiState.NONE || state == DownloadUiState.ERROR

/** A single icon + label button in the Mihon-style selection bottom bar. */
@Composable
fun RowScope.SelectionActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Spacer(Modifier.height(2.dp))
        Text(
            label, style = MaterialTheme.typography.labelSmall, color = color, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Komiho: 书籍展示序号 —— 优先 Komga 卷号 `metadata.number`，取不到回退整型 [BookDto.number]
 *  （仅 >0 才算，Komga 对无编号的书可能返回 0）；都没有返回 null。 */
val BookDto.displayNumber: String?
    get() = metadata.number?.takeIf { it.isNotBlank() }
        ?: number?.takeIf { it > 0 }?.toString()

/** Komiho: 书籍列表标题（有序号时前缀 "序号 · "）。列表行与网格卡片共用，保证两处序号口径一致。
 *  序号来源见 [displayNumber]；标题沿用 Komga 的 `metadata.title`，取不到回退文件名。 */
fun BookDto.titledWithNumber(
    seriesContext: String? = seriesTitle,
    useMetadata: Boolean = KomgaTitles.current(),
): String {
    val title = bookLabelInSeries(this, seriesContext, useMetadata)
    val n = displayNumber ?: return title
    val normalizedNumber = if ('.' in n) n.trimEnd('0').trimEnd('.') else n
    if (useMetadata && KomgaTitles.containsVolume(title, normalizedNumber)) {
        // If a distinct trailing volume is the only identifier, move it before the subtitle.
        val divider = title.lastIndexOf(" · ")
        if (divider > 0) {
            val tail = title.substring(divider + 3)
            val main = title.take(divider)
            if (KomgaTitles.containsVolume(tail, normalizedNumber) && !KomgaTitles.containsVolume(main, normalizedNumber)) {
                return "$tail · $main"
            }
        }
        return title
    }
    return "$n · $title"
}

@Composable
internal fun bookProgressLabel(book: BookDto): String {
    val progress = book.readProgress
    return when {
        progress?.completed == true -> composeStringResource(R.string.book_status_read)
        progress == null || progress.page <= 0 -> composeStringResource(R.string.book_status_unread)
        book.media.pagesCount > 0 -> composeStringResource(R.string.ui_book_progress, progress.page, book.media.pagesCount)
        else -> pluralStringResource(R.plurals.book_status_read_pages, progress.page, progress.page)
    }
}

/** The card handles selection, so the indicator replaces the download target without a second action. */
@Composable
internal fun BookSelectionIndicator(selected: Boolean) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        androidx.compose.material3.Checkbox(
            checked = selected,
            onCheckedChange = null,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/** List-mode book row — cover thumbnail + title + series + read state. */
@Composable
fun BookShelfListRow(
    client: KomgaApiClient,
    book: BookDto,
    seriesContext: String? = null,
    selected: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onLongClickLabel: String? = null,
    showDownload: Boolean = false,
    downloadState: (String) -> DownloadUiState? = { DownloadUiState.NONE },
    onDownloadClick: () -> Unit = {},
    marker: String? = null,
    selecting: Boolean = false,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else Color.Transparent,
        border = when {
            selected -> BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
            marker != null && !selecting -> BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface)
            else -> null
        },
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KomgaCover(
                client = client,
                url = client.bookThumbnailUrl(book.id),
                modifier = Modifier.width(48.dp).height(64.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (marker != null && !selecting) SeriesVolumeMarker(marker)
                Text(
                    text = book.titledWithNumber(seriesContext ?: book.seriesTitle),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val seriesTitle = book.seriesTitle
                if (seriesTitle != null && seriesContext == null) {
                    ShelfSeriesTitle(
                        name = seriesTitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                text = bookProgressLabel(book),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (showDownload || selecting) {
                Spacer(Modifier.width(8.dp))
                if (selecting) BookSelectionIndicator(selected) else DownloadBadge(
                    state = downloadState(book.id),
                    onDownloadClick = onDownloadClick,
                    modifier = Modifier.size(48.dp),
                )
            }
        }
    }
}

/** 书籍下载状态徽标：未下载=↓，下载中=进度圈，已下载=✓，失败=⚠可重试。 */
@Composable
fun DownloadBadge(
    state: DownloadUiState?,
    onDownloadClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        null -> Spacer(modifier) // Reserve the control while the local file index is being read.
        DownloadUiState.NONE -> IconButton(onClick = onDownloadClick, modifier = modifier) {
            Icon(Icons.Filled.Download, contentDescription = stringResource(MR.strings.desc_download), tint = MaterialTheme.colorScheme.onSurface)
        }
        DownloadUiState.QUEUED, DownloadUiState.DOWNLOADING -> Box(modifier, contentAlignment = Alignment.Center) {
            if (EinkMotion.isAnimationOff) {
                Text(composeStringResource(R.string.ui_download_busy), style = MaterialTheme.typography.labelSmall)
            } else {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
        DownloadUiState.DOWNLOADED -> Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Done,
                contentDescription = stringResource(MR.strings.desc_downloaded),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        DownloadUiState.UNAVAILABLE, DownloadUiState.ERROR -> IconButton(onClick = onDownloadClick, modifier = modifier) {
            Icon(Icons.Filled.Warning, contentDescription = composeStringResource(R.string.ui_download_retry), tint = MaterialTheme.colorScheme.error)
        }
    }
}

/**
 * Shared display-settings dialog. Mode + columns-per-row are always
 * editable (columns slider hides for list mode). Callers must keep the
 * dialog's local state so the selected chip highlights immediately.
 */
@Composable
fun DisplaySettingsDialog(
    displayMode: LibraryDisplayMode,
    onModeChange: (LibraryDisplayMode) -> Unit,
    columnCount: Int,
    isLandscape: Boolean,
    onColumnChange: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(composeStringResource(R.string.display_settings_title)) },
        text = {
            Column {
                Text(
                    text = composeStringResource(R.string.display_mode),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(LibraryDisplayMode.entries) { m ->
                        FilterChip(
                            selected = displayMode == m,
                            onClick = { onModeChange(m) },
                            label = { Text(m.labelText()) },
                        )
                    }
                }
                if (displayMode != LibraryDisplayMode.List) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = composeStringResource(
                            R.string.columns_per_row,
                            composeStringResource(if (isLandscape) R.string.orientation_landscape else R.string.orientation_portrait),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // 0 = auto.
                    Slider(
                        value = columnCount.toFloat(),
                        onValueChange = { onColumnChange(it.toInt()) },
                        valueRange = 0f..10f,
                        steps = 9,
                    )
                    Text(
                        text = if (columnCount == 0) {
                            composeStringResource(R.string.auto)
                        } else {
                            pluralStringResource(R.plurals.columns_count, columnCount, columnCount)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(composeStringResource(R.string.done)) } },
    )
}
