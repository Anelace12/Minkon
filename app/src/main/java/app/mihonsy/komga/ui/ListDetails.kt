package app.mihonsy.komga.ui

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.EinkMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tachiyomi.presentation.core.components.CombinedCircularProgressIndicator

internal data class ListDetails<T>(
    val title: String,
    val items: List<T>,
    // Only complete responses in server membership order can authorize a replace-all edit.
    val expectedMembers: List<String>?,
    @StringRes val failure: Int? = null,
) {
    val editable get() = failure == null && expectedMembers?.size == items.size
}

internal fun validListId(id: String) = id.isNotBlank() && id != "." && id != ".." &&
    id.none { it in "/\\?#%" || it.isISOControl() }

internal fun listFailureMessage(error: Exception): Int = when (val message = shelfFailureMessage(error)) {
    R.string.dashboard_connection_invalid, R.string.dashboard_server_unavailable -> message
    else -> R.string.load_failed_short
}

internal suspend fun KomgaApiClient.collectionDetails(id: String): ListDetails<SeriesDto> {
    require(validListId(id))
    val collection = getCollection(id)
    check(collection.id == id)
    val series = mutableListOf<SeriesDto>()
    var failure: Int? = null
    val ids = collection.seriesIds.distinct()
    for (sid in ids) {
        currentCoroutineContext().ensureActive()
        try {
            check(validListId(sid))
            val detail = getSeriesDetail(sid)
            check(detail.id == sid && !detail.deleted)
            series.add(detail)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = listFailureMessage(error)
            if (error is KomgaAuthException) break
        }
    }
    return ListDetails(
        collection.name, series,
        expectedMembers = ids.takeIf { !collection.filtered && failure == null && ids.size == collection.seriesIds.size },
        failure = if (failure != null && series.isNotEmpty()) R.string.collection_partial else failure,
    )
}

internal suspend fun KomgaApiClient.readlistDetails(id: String): ListDetails<BookDto> {
    require(validListId(id))
    val list = getReadlist(id)
    check(list.id == id)
    val books = getReadlistBooks(id)
    val byId = books.associateBy { it.id }
    check(byId.size == books.size && byId.keys.all(::validListId))
    // Filtered and older servers may omit bookIds. The books endpoint still gives a
    // usable reading order, but a replace-all PATCH needs a complete membership list.
    val declared = list.bookIds.toSet()
    val orderedIds = !list.filtered && declared.size == list.bookIds.size && declared.containsAll(byId.keys)
    val ordered = if (orderedIds) list.bookIds.mapNotNull(byId::get) else books
    val visible = ordered.filterNot { it.deleted }
    val missing = visible.size < books.size || (!list.filtered && list.bookIds.any { it !in byId })
    return ListDetails(
        list.name, visible, expectedMembers = list.bookIds.takeIf { orderedIds && !missing },
        failure = if (missing) R.string.readlist_partial else null,
    )
}

internal class ListDetailState<T> {
    var details by mutableStateOf<ListDetails<T>?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var revision by mutableIntStateOf(0)
        private set
    private var removing by mutableStateOf(false)
    val editable get() = !loading && !removing && details?.editable == true

    fun refresh() {
        if (loading || removing) return
        loading = true
        revision++
    }

    suspend fun load(fetch: suspend () -> ListDetails<T>) {
        val loaded = try {
            fetch()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ListDetails<T>("", emptyList(), null, listFailureMessage(error))
        }
        currentCoroutineContext().ensureActive()
        details = loaded
        loading = false
    }

    suspend fun remove(target: T, send: suspend (List<String>) -> Unit): Boolean {
        val current = details ?: return false
        val members = current.expectedMembers ?: return false
        val index = current.items.indexOf(target)
        if (!editable || index < 0) return false
        removing = true
        return try {
            send(members)
            details = current.copy(
                items = current.items - target,
                expectedMembers = members.filterIndexed { i, _ -> i != index },
            )
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A lost reply is not permission to repeat a replace-all PATCH.
            val failure = when (val message = listPickerFailure(error, writing = true)) {
                R.string.list_change_unknown -> R.string.list_remove_unconfirmed
                else -> message
            }
            details = current.copy(expectedMembers = null, failure = failure)
            false
        } finally {
            removing = false
        }
    }
}

@Composable
internal fun <T> rememberListDetail(
    client: KomgaApiClient,
    id: String,
    fetch: suspend () -> ListDetails<T>,
): ListDetailState<T> {
    val state = remember(client, id) { ListDetailState<T>() }
    LaunchedEffect(state, state.revision) { state.load(fetch) }
    return state
}

@Composable
internal fun ListChangeConfirmation(
    client: KomgaApiClient,
    @StringRes title: Int,
    message: String,
    @StringRes action: Int,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    // The question identifies the action. On a short screen give that space to the name.
    val compact = LocalWindowInfo.current.containerDpSize.height < 480.dp
    val app = LocalContext.current.applicationContext
    val prefs = remember(app) { KomgaPreferences(app) }
    val source = remember(client, prefs) {
        val accounts = prefs.connections()
        komgaShelfLabel(shelfAccount(client.readerScope, accounts), accounts)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = if (compact) null else ({ Text(stringResource(title)) }),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (source != null) {
                    Text(stringResource(R.string.shelf_source_context, source), style = MaterialTheme.typography.titleSmall)
                }
                Text(message)
            }
        },
        confirmButton = {
            TextButton(
                enabled = enabled,
                onClick = {
                    if (shelfAccount(client.readerScope, prefs.connections()) != null) {
                        onConfirm()
                    } else {
                        onDismiss()
                        Toast.makeText(app, R.string.dashboard_connection_invalid, Toast.LENGTH_LONG).show()
                    }
                },
            ) { Text(stringResource(action)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun <T> ListDetailPane(
    state: ListDetailState<T>,
    emptyMessage: String,
    modifier: Modifier,
    shelf: @Composable () -> Unit,
) {
    val failure = state.details?.failure
    val empty = state.details?.items.isNullOrEmpty()
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (state.loading && empty) {
            CombinedCircularProgressIndicator(progress = { 0f }, reducedMotion = EinkMotion.isAnimationOff)
        } else {
            if (failure != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(failure),
                        Modifier.weight(1f).heightIn(max = 96.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = state::refresh, enabled = !state.loading) {
                        Text(stringResource(if (empty) R.string.retry else R.string.list_reload))
                    }
                }
            }
            if (!empty) Box(Modifier.fillMaxSize()) { shelf() }
            else if (failure == null) Text(emptyMessage)
        }
    }
}
