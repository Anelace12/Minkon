package app.mihonsy.komga.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaException as ServerException
import app.mihonsy.komga.data.KomgaListChangedException
import app.mihonsy.komga.data.KomgaListPreflightException
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.EinkMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator

internal enum class ListKind(val title: Int, val empty: Int, val deleteMessage: Int) {
    Collections(
        R.string.section_collections, R.string.no_collections, R.string.list_delete_collection,
    ),
    ReadingLists(R.string.section_readlists, R.string.no_readlists, R.string.list_delete_readlist),
}

internal data class ListEntry(
    val kind: ListKind,
    val id: String,
    val name: String,
    val members: List<String>?,
    val filtered: Boolean,
) {
    val canDelete = !filtered && members != null && name.isNotBlank() && validListId(id)
}

@Composable
private fun ListEntry.countLabel(): String {
    val count = members?.size ?: return stringResource(R.string.list_count_unknown)
    return when (kind) {
        ListKind.Collections -> stringResource(R.string.series_in_collection, count)
        ListKind.ReadingLists -> pluralStringResource(R.plurals.list_book_count, count, count)
    }
}

internal fun listPickerFailure(error: Throwable, writing: Boolean): Int {
    if (error is CancellationException) throw error
    if (error is KomgaListChangedException) return R.string.list_update_blocked
    if (error is KomgaListPreflightException) {
        return error.cause?.let { listPickerFailure(it, writing = false) } ?: R.string.load_failed_short
    }
    val reason = shelfFailureMessage(error)
    if (reason == R.string.dashboard_connection_invalid) return reason
    if (writing && error is ServerException) {
        val status = error.statusCode
        if (status != null && status in 400..499 && status != 408) return R.string.list_change_rejected
    }
    if (writing) return R.string.list_change_unknown
    return reason.takeUnless { it == R.string.dashboard_remote_error } ?: R.string.load_failed_short
}

/** Older servers may omit member IDs from the index. A failed detail lookup is not a zero count. */
internal suspend fun KomgaApiClient.loadListIndex(kind: ListKind): List<ListEntry> {
    suspend fun members(ids: List<String>, filtered: Boolean, fetch: suspend () -> List<String>): List<String>? {
        if (filtered && ids.isEmpty()) return null
        val members = if (ids.isNotEmpty()) ids else try {
            currentCoroutineContext().ensureActive()
            fetch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        return members.takeIf { it.all(::validListId) && it.toSet().size == it.size }
    }

    val entries = when (kind) {
        ListKind.Collections -> getCollections().map { list ->
            check(validListId(list.id))
            ListEntry(kind, list.id, list.name, members(list.seriesIds, list.filtered) {
                val detail = getEditableCollection(list.id)
                check(detail.id == list.id && detail.name == list.name && !detail.filtered)
                detail.seriesIds
            }, list.filtered)
        }
        ListKind.ReadingLists -> getReadlists().map { list ->
            check(validListId(list.id))
            ListEntry(kind, list.id, list.name, members(list.bookIds, list.filtered) {
                val detail = getEditableReadlist(list.id)
                check(detail.id == list.id && detail.name == list.name && !detail.filtered)
                detail.bookIds
            }, list.filtered)
        }
    }
    check(entries.distinctBy { it.id }.size == entries.size)
    return entries
}

internal class ListIndexState(val kind: ListKind) {
    var entries by mutableStateOf<List<ListEntry>?>(null)
        private set
    var failure by mutableStateOf<Int?>(null)
        private set
    var failedTarget by mutableStateOf<String?>(null)
        private set
    var deleting by mutableStateOf(false)
        private set
    var revision by mutableIntStateOf(0)
        private set

    fun refresh() {
        if (deleting) return
        entries = null
        failure = null
        failedTarget = null
        revision++
    }

    suspend fun load(client: KomgaApiClient) {
        if (entries != null || failure != null) return
        val request = revision
        try {
            val result = client.loadListIndex(kind)
            currentCoroutineContext().ensureActive()
            if (request == revision) entries = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (request == revision) failure = listFailureMessage(error)
        }
    }

    suspend fun delete(client: KomgaApiClient, target: ListEntry) {
        val members = target.members ?: return
        if (deleting || !target.canDelete || entries?.any { it === target } != true) return
        deleting = true
        try {
            when (kind) {
                ListKind.Collections -> client.deleteCollection(target.id, expectedMembers = members, expectedName = target.name)
                ListKind.ReadingLists -> client.deleteReadlist(target.id, expectedMembers = members, expectedName = target.name)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Keep the result visible even if the list no longer exists. Reload only reads.
            failedTarget = target.name
            failure = when (val message = listPickerFailure(error, writing = true)) {
                R.string.list_change_unknown -> R.string.list_delete_unconfirmed
                else -> message
            }
        } finally {
            deleting = false
            entries = null
            revision++
        }
    }
}

@Composable
internal fun ListsTab(
    client: KomgaApiClient,
    onReadlistClick: (String, String) -> Unit,
    onCollectionClick: (String, String) -> Unit,
    onBookClick: suspend (String) -> Unit,
) {
    val scope = key(client) { rememberCoroutineScope() }
    val indexes = remember(client) { ListKind.entries.associateWith { ListIndexState(it) } }
    var pendingDelete by remember(client) { mutableStateOf<ListEntry?>(null) }
    var segment by rememberSaveable { mutableIntStateOf(0) }
    val index = ListKind.entries.getOrNull(segment - 1)?.let { indexes.getValue(it) }

    // A detail screen may have changed either list. Invalidate both caches on return
    // but only fetch the visible one, and never discard an unacknowledged result.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, client) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) paused = true
            if (event == Lifecycle.Event.ON_RESUME && paused) {
                paused = false
                pendingDelete = null
                indexes.values.forEach { if (it.failedTarget == null) it.refresh() }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(index, index?.revision) { index?.load(client) }

    Column(Modifier.fillMaxSize()) {
        val tabs = listOf(R.string.tab_downloads) + ListKind.entries.map { it.title }
        SecondaryTabRow(selectedTabIndex = segment) {
            tabs.forEachIndexed { tab, label ->
                // Keep the full tab width for English labels at 320 dp and large type.
                Tab(selected = segment == tab, onClick = { segment = tab }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        stringResource(label),
                        modifier = Modifier.padding(horizontal = 2.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        if (index == null) {
            DownloadsTab(client = client, onBookClick = onBookClick)
        } else key(index) {
            val kind = index.kind
            val entries = index.entries
            val scroll = rememberLazyListState()
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val error = index.failure
                when {
                    error != null -> ListIndexFailure(error, index.failedTarget, index::refresh)
                    entries == null -> CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = EinkMotion.isAnimationOff)
                    entries.isEmpty() -> Text(stringResource(kind.empty))
                    else -> LazyColumn(
                        state = scroll,
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(entries, key = { it.id }) { entry ->
                            ListEntryRow(
                                client, entry, enabled = !index.deleting,
                                open = if (kind == ListKind.Collections) onCollectionClick else onReadlistClick,
                                confirmDelete = { pendingDelete = entry },
                                reload = index::refresh,
                            )
                        }
                    }
                }
            }
        }
    }
    pendingDelete?.let { target ->
        ListChangeConfirmation(
            client = client,
            title = R.string.confirm_delete_title,
            message = stringResource(
                target.kind.deleteMessage, target.name,
                target.countLabel(),
            ),
            action = R.string.delete,
            enabled = index != null && !index.deleting && target.canDelete,
            onDismiss = { pendingDelete = null },
            onConfirm = confirm@{
                if (pendingDelete !== target || index == null || target.kind != index.kind) return@confirm
                pendingDelete = null
                scope.launch { index.delete(client, target) }
            },
        )
    }
}

@Composable
private fun ListIndexFailure(error: Int, target: String?, refresh: () -> Unit) {
    val action: @Composable () -> Unit = {
        TextButton(onClick = refresh) {
            Text(stringResource(if (target == null) R.string.retry else R.string.list_reload))
        }
    }
    // On a short display the tabs can leave room for only two lines. Keep the
    // recovery action out of the scrollable message, including on a large font.
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        if (maxHeight < 180.dp && maxWidth >= 360.dp) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    if (target != null) Text(target, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(error), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                action()
            }
        } else {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (target != null) Text(target, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(stringResource(error), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                action()
            }
        }
    }
}

@Composable
private fun ListEntryRow(
    client: KomgaApiClient,
    entry: ListEntry,
    enabled: Boolean,
    open: (String, String) -> Unit,
    confirmDelete: () -> Unit,
    reload: () -> Unit,
) {
    var menuOpen by remember(entry, enabled) { mutableStateOf(false) }
    Box {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth().combinedClickable(
                enabled = enabled,
                onClick = { open(entry.id, entry.name) },
                onLongClickLabel = if (entry.canDelete) stringResource(R.string.delete) else null,
                onLongClick = if (entry.canDelete) ({ menuOpen = true }) else null,
            ),
        ) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                val first = entry.members?.firstOrNull()
                val cover = Modifier.width(42.dp).height(56.dp)
                if (first != null) {
                    val url = when (entry.kind) {
                        ListKind.Collections -> client.seriesThumbnailUrl(first)
                        ListKind.ReadingLists -> client.bookThumbnailUrl(first)
                    }
                    KomgaCover(client = client, url = url, modifier = cover)
                } else {
                    Box(cover.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(6.dp)))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        when {
                            entry.filtered -> stringResource(R.string.list_filtered)
                            else -> entry.countLabel()
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (entry.members == null && !entry.filtered) {
                    TextButton(onClick = reload, enabled = enabled) { Text(stringResource(R.string.list_reload)) }
                }
                Text("›", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    confirmDelete()
                },
            )
        }
    }
}
