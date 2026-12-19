package app.mihonsy.komga.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaException as ServerException
import app.mihonsy.komga.data.sync.MarkOutcome
import app.mihonsy.komga.data.sync.ProgressJournal
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/** Directory reads can be cancelled immediately. Once a mutation has started, keep
 * waiting for its response so the user knows exactly which items remain to be done. */
internal class BatchControl : () -> Boolean {
    private val stopped = CompletableDeferred<Unit>()
    override fun invoke() = stopped.isCompleted
    fun stop() = stopped.complete(Unit)

    suspend fun <T : Any> lookup(read: suspend () -> T): T? = coroutineScope {
        if (stopped.isCompleted) return@coroutineScope null
        val pending = async { read() }
        try {
            select {
                stopped.onAwait { null }
                pending.onAwait { it }
            }
        } finally {
            pending.cancel()
        }
    }
}

// An interrupted membership lookup has not submitted any progress change.
internal class BatchLookupFailure(val reason: Exception) : Exception(reason)

internal data class BatchResult(
    val remaining: Set<String>,
    val confirmed: Int,
    val unconfirmedId: String?,
    val blocked: Boolean,
    val changed: Boolean,
    val failure: Exception?,
)

// A busy book does not prevent independent edits. Stop on a transport failure instead of
// making the reader wait for a timeout for every remaining volume.
internal suspend fun markBatch(
    ids: Set<String>,
    stop: () -> Boolean,
    mark: suspend (String) -> MarkOutcome,
): BatchResult {
    val remaining = ids.toMutableSet()
    var confirmed = 0
    var unconfirmedId: String? = null
    var blocked = false
    var changed = false
    var failure: Exception? = null
    for (id in ids) {
        currentCoroutineContext().ensureActive()
        if (stop()) break
        try {
            val outcome = mark(id)
            if (outcome == MarkOutcome.Stopped) break
            if (outcome == MarkOutcome.Blocked) {
                blocked = true
                continue
            }
            if (outcome == MarkOutcome.AcceptedWithLocalChange) changed = true
            remaining.remove(id)
            confirmed++
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            failure = (e as? BatchLookupFailure)?.reason ?: e
            // A gateway may time out AFTER the origin commits. DNS and connect failures,
            // on the other hand, happen before any request can reach the server.
            val uncertain = when (e) {
                is UnknownHostException, is ConnectException, is NoRouteToHostException -> false
                is IOException -> true
                is ServerException -> e.statusCode in listOf(408, 500, 502, 504)
                else -> false
            }
            if (uncertain) {
                unconfirmedId = id
                remaining.remove(id)
            }
            break
        }
    }
    return BatchResult(remaining, confirmed, unconfirmedId, blocked, changed, failure)
}

// Dispose the job as well as the selection when switching accounts or shelf queries.
@Composable
internal fun rememberBatchSelection(client: KomgaApiClient, query: String? = null): BatchSelection =
    key(client, query) {
        val scope = rememberCoroutineScope()
        val context = LocalContext.current
        remember { BatchSelection(scope, context) }
    }

internal class BatchSelection(private val scope: CoroutineScope, private val context: Context) {
    private var control: BatchControl? = null
    var active by mutableStateOf(false)
        private set
    var ids by mutableStateOf<Set<String>>(emptySet())
        private set
    var marking by mutableStateOf(false)
        private set
    var stopping by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun select(selection: Set<String>) {
        if (marking) return
        active = true
        ids = selection
        notice = null
    }

    fun toggle(id: String) = select(if (id in ids) ids - id else ids + id)

    fun close() {
        if (marking) {
            // A write may already be on the wire. Account for its response before stopping.
            stopping = true
            control?.stop()
        } else {
            active = false
            ids = emptySet()
            notice = null
        }
    }

    fun mark(
        snapshot: Set<String>,
        onDataChanged: () -> Unit,
        titleFor: (String) -> String,
        sendMark: suspend ProgressJournal.(String, BatchControl) -> MarkOutcome,
    ) {
        // A second tap can arrive after the first request completes but before recomposition.
        if (marking || !active || snapshot.isEmpty() || !ids.containsAll(snapshot)) return
        val batch = BatchControl()
        control = batch
        marking = true
        stopping = false
        notice = null
        scope.launch {
            val journal by lazy { ProgressJournal(context.applicationContext) }
            val result = markBatch(snapshot, stop = batch) { id ->
                withContext(Dispatchers.IO) { journal.sendMark(id, batch) }
            }
            currentCoroutineContext().ensureActive()
            control = null
            marking = false
            stopping = false
            ids = result.remaining
            val summary = context.getString(R.string.batch_accepted, result.confirmed, snapshot.size)
            if (result.confirmed == snapshot.size && !result.changed) {
                close()
                Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
            } else {
                notice = buildList {
                    if (batch() && result.remaining.isNotEmpty()) add(context.getString(R.string.batch_stopped))
                    add(summary)
                    result.unconfirmedId?.let { id ->
                        add(context.getString(R.string.batch_unconfirmed_item, titleFor(id)))
                    }
                    if (result.changed) add(context.getString(R.string.batch_local_changed))
                    if (result.blocked) add(context.getString(R.string.shelf_progress_busy))
                    result.failure?.takeIf { result.unconfirmedId == null }?.let { error ->
                        val reason = shelfFailureMessage(error)
                        if (reason != R.string.dashboard_remote_error) add(context.getString(reason))
                        else add(context.getString(R.string.batch_failed))
                    }
                }.joinToString(" · ")
            }
            if (!batch() || result.confirmed > 0 || result.unconfirmedId != null) onDataChanged()
        }
    }
}

@Composable
internal fun BatchSelectionBar(
    selection: BatchSelection,
    selectedCount: Int,
    canSelectAll: Boolean = true,
    allIds: () -> Set<String>,
) {
    val notice = selection.notice
    val compact = LocalWindowInfo.current.containerDpSize.height < 480.dp || (notice?.length ?: 0) > 140
    var showResult by remember(selection, notice, compact) { mutableStateOf(compact && notice != null) }
    if (notice != null && showResult) {
        AlertDialog(
            onDismissRequest = { showResult = false },
            text = { Text(notice, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { showResult = false }) { Text(stringResource(android.R.string.ok)) }
            },
        )
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = selection::close, enabled = !selection.stopping) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel))
                }
                Text(
                    when {
                        selection.stopping -> stringResource(R.string.batch_stopping)
                        selection.marking -> stringResource(R.string.batch_marking)
                        else -> stringResource(R.string.selected_count, selectedCount)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (compact && notice != null) {
                    TextButton(onClick = { showResult = true }) {
                        Text(
                            stringResource(R.string.batch_result),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            textDecoration = TextDecoration.Underline,
                        )
                    }
                }
                IconButton(enabled = canSelectAll && !selection.marking, onClick = { selection.select(allIds()) }) {
                    Icon(Icons.Filled.SelectAll, contentDescription = stringResource(R.string.select_all))
                }
                IconButton(enabled = canSelectAll && !selection.marking, onClick = { selection.select(allIds() - selection.ids) }) {
                    Icon(Icons.Outlined.FlipToBack, contentDescription = stringResource(R.string.select_inverse))
                }
            }
            if (!compact && notice != null) {
                Text(
                    notice,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                )
            }
        }
    }
}
