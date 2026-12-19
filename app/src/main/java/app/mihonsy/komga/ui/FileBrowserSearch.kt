package app.mihonsy.komga.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@Stable
internal class FileBrowserSearch {
    var active by mutableStateOf(false)
    var query by mutableStateOf("")
    var recursive by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
        private set
    fun retry() { attempt++ }

    val filtering get() = active && query.isNotBlank()
    val scanningTree get() = filtering && recursive

    // Filtering a long folder must not overwrite the folder's own scroll position.
    @Composable
    fun listState() = key(query, recursive) { rememberLazyListState() }

    @Composable
    fun gridState() = key(query, recursive) { rememberLazyGridState() }

    fun close() {
        active = false
        query = ""
        recursive = false
    }
}

@Composable
internal fun FileSearchField(search: FileBrowserSearch, alwaysRecursive: Boolean = false) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    BackHandler(onBack = search::close)
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = search::close) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_close_search))
        }
        OutlinedTextField(
            value = search.query,
            onValueChange = { search.query = it },
            modifier = Modifier.weight(1f).focusRequester(focus),
            placeholder = {
                Text(stringResource(R.string.search_current_dir_hint), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            trailingIcon = if (search.query.isNotEmpty()) {
                {
                    IconButton(onClick = { search.query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear))
                    }
                }
            } else null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        )
    }
    if (!alwaysRecursive) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(search.recursive, role = Role.Checkbox) { search.recursive = it }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = search.recursive, onCheckedChange = null)
            Text(
                text = stringResource(R.string.search_subdir),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
            )
        }
    }
    LaunchedEffect(focus) { focus.requestFocus() }
}

private const val SEARCH_LIMIT = 500

internal enum class ScanOutcome { Complete, Incomplete, LimitReached }

/** Display names relative to the search root. Raw remote URLs, account names
 * and document provider IDs never become the path shown in a result. */
internal data class SearchFolder<D>(val directory: D, val segments: List<String> = emptyList()) {
    val label: String? get() = segments.takeIf { it.isNotEmpty() }?.joinToString(" / ")
}

/** Visit nearer directories first. Pause between directories without starting the walk over.
 * A failed directory must not hide other results or turn cancellation into another network call. */
internal suspend fun <D : Any, E> searchFileTree(
    root: D,
    query: String,
    awaitVisible: suspend () -> Unit,
    list: suspend (D) -> List<E>,
    name: (E) -> String?,
    directory: (E) -> D?,
    identity: (E) -> String,
    publish: suspend (SearchFolder<D>, List<E>) -> Unit,
): ScanOutcome {
    val pending = ArrayDeque<SearchFolder<D>>()
    pending.addLast(SearchFolder(root))
    val directories = hashSetOf<D>(root)
    val matches = hashSetOf<String>()
    var outcome = ScanOutcome.Complete
    val context = currentCoroutineContext()
    while (pending.isNotEmpty()) {
        context.ensureActive()
        awaitVisible()
        val folder = pending.removeFirst()
        val entries = try {
            list(folder.directory)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            context.ensureActive()
            outcome = ScanOutcome.Incomplete
            continue
        }
        context.ensureActive()
        val batch = mutableListOf<E>()
        for (entry in entries) {
            context.ensureActive()
            val label = name(entry) ?: continue
            val child = directory(entry)
            if (child != null && directories.add(child)) {
                if (folder.segments.size < 20) {
                    pending.addLast(SearchFolder(child, folder.segments + label))
                } else {
                    outcome = ScanOutcome.Incomplete
                }
            }
            if (!label.contains(query, ignoreCase = true) || !matches.add(identity(entry))) continue
            batch.add(entry)
            if (matches.size == SEARCH_LIMIT) {
                publish(folder, batch)
                return ScanOutcome.LimitReached
            }
            if (batch.size == 32) {
                publish(folder, batch.toList())
                batch.clear()
            }
        }
        if (batch.isNotEmpty()) publish(folder, batch)
    }
    return outcome
}

@Stable
internal class FileMatches<D, E>(searching: Boolean) {
    private val folders = mutableMapOf<E, SearchFolder<D>>()
    val items = mutableStateListOf<E>()
    fun folder(item: E) = folders[item]
    fun append(folder: SearchFolder<D>, batch: List<E>) {
        for (entry in batch) folders[entry] = folder
        items.addAll(batch)
    }
    var loading by mutableStateOf(searching)
    var outcome by mutableStateOf(ScanOutcome.Complete)
    val complete get() = !loading && outcome == ScanOutcome.Complete
}

@Composable
internal fun <D : Any, E> rememberFileMatches(
    search: FileBrowserSearch,
    root: D,
    revision: Int = 0,
    list: suspend (D) -> List<E>,
    name: (E) -> String?,
    directory: (E) -> D?,
    identity: (E) -> String,
): FileMatches<D, E> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val query = search.query.takeIf { search.scanningTree }
    // An old row cannot be opened during the new query's debounce or after a root change.
    val result = remember(query, root, revision, search.attempt) { FileMatches<D, E>(query != null) }
    LaunchedEffect(result, lifecycle) {
        if (query == null) return@LaunchedEffect
        delay(300)
        result.outcome = withContext(Dispatchers.IO) {
            searchFileTree(
                root, query,
                awaitVisible = { lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) } },
                list, name, directory, identity,
            ) { folder, batch ->
                withContext(Dispatchers.Main.immediate) { result.append(folder, batch) }
            }
        }
        result.loading = false
    }
    return result
}

@Composable
internal fun FileSearchNotice(outcome: ScanOutcome, retry: () -> Unit) {
    if (outcome == ScanOutcome.Complete) return
    FileSearchNotice(
        message = if (outcome == ScanOutcome.LimitReached) {
            stringResource(R.string.file_search_limit, SEARCH_LIMIT)
        } else {
            stringResource(R.string.file_search_incomplete)
        },
        retry = if (outcome == ScanOutcome.Incomplete) retry else null,
    )
}

@Composable
internal fun FileSearchNotice(message: String, retry: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
        )
        if (retry != null) {
            TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
internal fun FileSearchLocation(folder: String?) {
    if (folder != null) {
        Text(
            text = folder,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
    }
}
