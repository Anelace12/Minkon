package app.mihonsy.komga.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource as composeStringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.EinkMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ---------- Search tab ----------

private val SearchAuthorsSaver = androidx.compose.runtime.saveable.listSaver<List<AuthorDto>, String>(
    save = { authors -> authors.flatMap { listOf(it.name, it.role.orEmpty()) } },
    restore = { values -> values.chunked(2).map { AuthorDto(it[0], it[1].ifEmpty { null }) } },
)

@Composable
internal fun SearchSeriesSubtitle.displayText(): String? = when {
    ordinal == null -> label
    label == null -> composeStringResource(R.string.komga_search_result_number, ordinal)
    else -> composeStringResource(R.string.komga_search_result_number_and_folder, ordinal, label)
}

/** Search owns this tab body until Back or Close restores the browsing state. */
@Composable
internal fun EmbeddedSearch(
    client: KomgaApiClient,
    modifier: Modifier = Modifier,
    displayMode: LibraryDisplayMode,
    columns: Int,
    searchScope: KomgaSearchScope,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onSeriesClick: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val searchFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(requestFocus) {
        if (requestFocus) {
            searchFocus.requestFocus()
            onFocusRequested()
        }
    }
    fun openSeries(id: String) {
        focusManager.clearFocus()
        keyboard?.hide()
        onSeriesClick(id)
    }
    var query by rememberSaveable { mutableStateOf("") }
    var selTags by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var selAuthors by rememberSaveable(stateSaver = SearchAuthorsSaver) { mutableStateOf<List<AuthorDto>>(emptyList()) }
    var allTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var allAuthors by remember { mutableStateOf<List<AuthorDto>>(emptyList()) }
    var tagsOpen by remember { mutableStateOf(false) }
    var authorsOpen by remember { mutableStateOf(false) }

    val hasFilter = selTags.isNotEmpty() || selAuthors.isNotEmpty()
    val hasCriteria = query.isNotBlank() || hasFilter
    val einkPref = remember { Injekt.get<UiPreferences>().einkMode }
    val eink by remember(einkPref) { einkPref.changes() }.collectAsState(initial = einkPref.get())
    // State and effects are scoped to this exact connection, library and set of criteria.
    val criteria = remember(searchScope, query, selTags, selAuthors) { Any() }
    var batches by remember(criteria) { mutableStateOf(SearchBatches()) }
    var failed by remember(criteria) { mutableStateOf<Int?>(null) }
    var fetching by remember(criteria) { mutableStateOf(false) }
    var request by remember(criteria) { mutableIntStateOf(0) }
    var restart by remember(criteria) { mutableStateOf(false) }
    val results = batches.items
    val useMetadata = KomgaTitles.current()
    val subtitles = remember(results, useMetadata) { searchSeriesSubtitles(results, useMetadata) }
    val listState = key(query, selTags, selAuthors) { rememberLazyListState() }
    val gridState = key(query, selTags, selAuthors) { rememberLazyGridState() }
    fun submit(fromStart: Boolean) {
        if (fetching || !hasCriteria || (!fromStart && batches.nextPage == null)) return
        restart = fromStart
        request++
    }
    fun search() {
        focusManager.clearFocus()
        keyboard?.hide()
        submit(fromStart = true)
    }

    LaunchedEffect(client, criteria, request) {
        if (!hasCriteria) return@LaunchedEffect
        if (request == 0) delay(300)
        val previous = if (restart) SearchBatches() else batches
        val page = previous.nextPage ?: return@LaunchedEffect
        failed = null
        fetching = true
        try {
            val response = searchScope.find(client, query, selTags, selAuthors, page)
            batches = previous.append(response)
            restart = false
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (ex: Exception) {
            failed = shelfFailureMessage(ex)
        } finally {
            fetching = false
        }
    }
    val hasMore = batches.nextPage != null
    if (!eink && results.isNotEmpty() && hasMore) {
        LaunchedEffect(results.size, displayMode) {
            snapshotFlow {
                if (displayMode == LibraryDisplayMode.List) listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
                else gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            }.first { it != null && it >= results.size - 12 }
            if (failed == null) submit(fromStart = false)
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(composeStringResource(R.string.search_series_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.weight(1f).focusRequester(searchFocus),
            )
            TextButton(
                onClick = ::search,
                enabled = hasCriteria && !fetching,
            ) { Text(composeStringResource(R.string.search_action)) }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box {
                FilterChip(
                    selected = tagsOpen,
                    onClick = {
                        tagsOpen = true
                        if (allTags.isEmpty()) {
                            scope.launch { allTags = runCatching { client.getSeriesTags(searchScope.libraryId) }.getOrDefault(emptyList()) }
                        }
                    },
                    label = { Text(composeStringResource(R.string.filter_tags) + if (selTags.isNotEmpty()) " (${selTags.size})" else "") },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                )
                DropdownMenu(expanded = tagsOpen, onDismissRequest = { tagsOpen = false }) {
                    if (allTags.isEmpty()) {
                        DropdownMenuItem(text = { Text(composeStringResource(R.string.no_match_results)) }, onClick = { tagsOpen = false })
                    }
                    allTags.forEach { t ->
                        val checked = selTags.contains(t)
                        DropdownMenuItem(
                            text = { Text(t) },
                            trailingIcon = { if (checked) Icon(Icons.Filled.Check, contentDescription = null) },
                            onClick = { selTags = if (checked) selTags - t else selTags + t },
                        )
                    }
                }
            }

            Box {
                FilterChip(
                    selected = authorsOpen,
                    onClick = {
                        authorsOpen = true
                        if (allAuthors.isEmpty()) {
                            scope.launch { allAuthors = runCatching { client.getSeriesAuthors(searchScope.libraryId) }.getOrDefault(emptyList()) }
                        }
                    },
                    label = { Text(composeStringResource(R.string.filter_authors) + if (selAuthors.isNotEmpty()) " (${selAuthors.size})" else "") },
                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                )
                DropdownMenu(expanded = authorsOpen, onDismissRequest = { authorsOpen = false }) {
                    if (allAuthors.isEmpty()) {
                        DropdownMenuItem(text = { Text(composeStringResource(R.string.no_match_results)) }, onClick = { authorsOpen = false })
                    }
                    allAuthors.forEach { a ->
                        val checked = selAuthors.contains(a)
                        DropdownMenuItem(
                            text = { Text(if (a.role.isNullOrBlank()) a.name else "${a.name} (${a.role})") },
                            trailingIcon = { if (checked) Icon(Icons.Filled.Check, contentDescription = null) },
                            onClick = { selAuthors = if (checked) selAuthors - a else selAuthors + a },
                        )
                    }
                }
            }
        }

        // ── Selected filter chips (removable) ──
        if (hasFilter) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                selTags.forEach { t ->
                    FilterChip(
                        selected = true,
                        onClick = { selTags = selTags - t },
                        label = { Text(t) },
                        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = composeStringResource(R.string.clear)) },
                    )
                }
                selAuthors.forEach { a ->
                    FilterChip(
                        selected = true,
                        onClick = { selAuthors = selAuthors - a },
                        label = { Text(if (a.role.isNullOrBlank()) a.name else "${a.name} (${a.role})") },
                        trailingIcon = { Icon(Icons.Filled.Close, contentDescription = composeStringResource(R.string.clear)) },
                    )
                }
                TextButton(onClick = {
                    selTags = emptyList(); selAuthors = emptyList()
                }) { Text(composeStringResource(R.string.filter_clear)) }
            }
        }

        if (results.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val loaded = if (hasMore && batches.total > results.size) {
                    composeStringResource(R.string.shelf_match_count, results.size, batches.total)
                } else {
                    composeStringResource(R.string.library_series_count, results.size)
                }
                Text(loaded, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                when {
                    fetching -> Text(composeStringResource(R.string.shelf_loading))
                    failed != null -> TextButton(onClick = { submit(restart) }) {
                        Text(composeStringResource(R.string.shelf_retry_more))
                    }
                    hasMore -> TextButton(onClick = { submit(fromStart = false) }) {
                        Text(composeStringResource(R.string.shelf_more))
                    }
                }
            }
        }
        when {
            !hasCriteria -> Unit
            results.isEmpty() && failed != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(composeStringResource(checkNotNull(failed)), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = ::search) { Text(composeStringResource(R.string.retry)) }
                }
            }
            results.isEmpty() && hasMore -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = EinkMotion.isAnimationOff)
            }
            results.isEmpty() -> Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(composeStringResource(R.string.no_match_results), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (query.isNotBlank()) {
                        Text(
                            text = composeStringResource(R.string.komga_search_try_full_title),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            eink -> key(query, selTags, selAuthors) {
                EinkSeriesShelf(
                    modifier = Modifier.fillMaxSize(),
                    client = client,
                    series = results,
                    storageKey = null,
                    mode = displayMode,
                    columns = columns,
                    selectedIds = emptySet(),
                    onOpen = ::openSeries,
                    onLongClick = null,
                    totalItems = batches.total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    subtitles = subtitles,
                    onNearEnd = if (hasMore) {
                        { if (failed == null) submit(fromStart = false) }
                    } else null,
                )
            }
            else -> if (displayMode == LibraryDisplayMode.List) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(results, key = { it.id }) { s ->
                        LibrarySeriesListRow(
                            client,
                            s,
                            onClick = { openSeries(s.id) },
                            subtitle = subtitles[s.id]?.displayText(),
                        )
                    }
                }
            } else {
                // 与库 tab 完全一致的显示模式：compact/comfortable 间距 + 自适应或固定列数
                val isCompact = displayMode == LibraryDisplayMode.CompactGrid
                // 松散网格用 128.dp：手机窄屏至少 2 列（168.dp 窄屏只够 1 列）。
                val adaptiveMin = if (isCompact) 96.dp else 128.dp
                val hSpace = if (isCompact) 4.dp else 8.dp
                val vSpace = if (isCompact) 6.dp else 12.dp
                val cells = if (columns > 0) {
                    GridCells.Fixed(columns)
                } else {
                    GridCells.Adaptive(minSize = adaptiveMin)
                }
                LazyVerticalGrid(
                    state = gridState,
                    columns = cells,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(hSpace),
                    verticalArrangement = Arrangement.spacedBy(vSpace),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(results, key = { it.id }) { s ->
                        LibrarySeriesCard(
                            client,
                            s,
                            onClick = { openSeries(s.id) },
                            titleInside = isCompact,
                            subtitle = subtitles[s.id]?.displayText(),
                        )
                    }
                }
            }
        }
    }
}
