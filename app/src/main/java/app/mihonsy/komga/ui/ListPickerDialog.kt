package app.mihonsy.komga.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.mihonsy.komga.data.EmptySeriesForListException
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.seriesBookIdsForList
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class ListPickerAction { BooksToReadlist, SeriesToReadlist, SeriesToCollection }

internal data class ListChoice(val id: String, val name: String, val filtered: Boolean)

/** Owned by one dialog and its selected IDs. All transitions happen on the UI thread. */
internal class ListPickerState(
    private val client: KomgaApiClient,
    private val action: ListPickerAction,
    selected: List<String>,
) {
    private val ids = selected.distinct()
    val collection = action == ListPickerAction.SeriesToCollection
    var choices by mutableStateOf<List<ListChoice>>(emptyList())
        private set
    var failure by mutableStateOf<Int?>(null)
        private set
    var step by mutableStateOf(Step.Initial)
        private set
    val canDismiss get() = step != Step.Writing && step != Step.Saved

    enum class Step { Initial, Loading, Ready, Preparing, Writing, Failed, Saved }

    fun canCreate(query: String): Boolean {
        val name = query.trim()
        return step == Step.Ready && name.isNotEmpty() && choices.none { it.name.trim() == name }
    }

    suspend fun reload() {
        if (step != Step.Initial && step != Step.Failed) return
        step = Step.Loading
        failure = null
        try {
            val loaded = if (collection) {
                client.getCollections().map { ListChoice(it.id, it.name, it.filtered) }
            } else {
                client.getReadlists().map { ListChoice(it.id, it.name, it.filtered) }
            }
            currentCoroutineContext().ensureActive()
            check(loaded.all { validListId(it.id) && it.name.isNotBlank() })
            check(loaded.distinctBy { it.id }.size == loaded.size)
            choices = loaded
            step = Step.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = listPickerFailure(error, writing = false)
            step = Step.Failed
        }
    }

    /** A null choice creates a list. Take the submission before the first suspension.
     * After an uncertain response a retry only reloads choices, never repeats the mutation. */
    suspend fun submit(choice: ListChoice?, query: String): Boolean {
        if (step != Step.Ready) return false
        if (choice == null && !canCreate(query)) return false
        if (choice != null && (choice.filtered || choice !in choices)) return false
        step = Step.Preparing
        try {
            check(ids.isNotEmpty() && ids.all(::validListId))
            val members = if (action == ListPickerAction.SeriesToReadlist) client.seriesBookIdsForList(ids) else ids
            check(members.all(::validListId))
            currentCoroutineContext().ensureActive()
            step = Step.Writing
            when {
                collection && choice != null -> client.addSeriesToCollection(choice.id, members, expectedName = choice.name)
                collection -> client.createCollection(query.trim(), members)
                choice != null -> client.addBooksToReadlist(choice.id, members, expectedName = choice.name)
                else -> client.createReadlist(query.trim(), members)
            }
            currentCoroutineContext().ensureActive()
            step = Step.Saved
            return true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = when {
                error is EmptySeriesForListException -> R.string.list_picker_empty_series
                step == Step.Preparing && error is IllegalStateException -> R.string.list_picker_incomplete
                else -> listPickerFailure(error, writing = step == Step.Writing)
            }
            step = Step.Failed
            return false
        }
    }
}

@Composable
internal fun ListPickerDialog(
    state: ListPickerState,
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
) = key(state) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val collection = state.collection
    var query by rememberSaveable { mutableStateOf("") }
    val choices = remember(state.choices, query) {
        state.choices.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    LaunchedEffect(state) { state.reload() }

    fun submit(choice: ListChoice?) {
        val name = query
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!state.submit(choice, name)) return@launch
            val message = when {
                choice == null -> R.string.created_and_added
                collection -> R.string.added_to_collection
                else -> R.string.added_to_readlist
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            onAdded()
        }
    }

    fun dismiss() {
        if (!state.canDismiss) return
        scope.cancel()
        onDismiss()
    }

    val title = stringResource(if (collection) R.string.add_to_collection_title else R.string.add_to_readlist_title)
    val prompt = stringResource(if (collection) R.string.search_or_create_collection else R.string.search_or_create_readlist)
    val window = LocalWindowInfo.current.containerDpSize
    val short = window.height < 480.dp && window.width >= 400.dp
    val field: @Composable (Modifier) -> Unit = { modifier ->
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text(prompt, maxLines = if (short) 1 else 2, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = modifier,
        )
    }
    val cancel: @Composable () -> Unit = {
        TextButton(onClick = ::dismiss, enabled = state.canDismiss) { Text(stringResource(R.string.cancel)) }
    }
    val create: @Composable () -> Unit = {
        TextButton(onClick = { submit(null) }, enabled = state.canCreate(query)) { Text(stringResource(R.string.create)) }
    }
    val results: LazyListScope.() -> Unit = {
        if (choices.isEmpty()) item {
            val message = when {
                query.isNotBlank() -> R.string.no_match_create_hint
                collection -> R.string.no_collections
                else -> R.string.no_readlists
            }
            Text(stringResource(message), style = MaterialTheme.typography.bodySmall)
        }
        items(choices, key = { it.id }) { choice ->
            TextButton(
                onClick = { submit(choice) },
                enabled = !choice.filtered,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text(
                    if (choice.filtered) stringResource(R.string.list_picker_read_only, choice.name) else choice.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            HorizontalDivider()
        }
    }

    if (short && state.step == ListPickerState.Step.Ready) {
        // Keep the search field and both actions in the visible area above the IME.
        // When the keyboard closes the results get the full remaining height.
        Dialog(
            onDismissRequest = ::dismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            Surface(
                modifier = Modifier.systemBarsPadding().imePadding().padding(horizontal = 12.dp)
                    .widthIn(max = 600.dp).fillMaxWidth().semantics { paneTitle = title },
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val showTitle = maxHeight >= 160.dp
                    val showResults = maxHeight >= 110.dp
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (showTitle) Text(title, style = MaterialTheme.typography.titleMedium)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            field(Modifier.weight(1f))
                            cancel()
                            create()
                        }
                        if (showResults) LazyColumn(Modifier.fillMaxWidth(), content = results)
                    }
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = ::dismiss,
            title = if (short) null else ({ Text(title) }),
            text = {
                when (state.step) {
                    ListPickerState.Step.Initial, ListPickerState.Step.Loading -> Text(stringResource(R.string.list_picker_loading))
                    ListPickerState.Step.Preparing -> Text(stringResource(R.string.list_picker_preparing))
                    ListPickerState.Step.Writing, ListPickerState.Step.Saved -> Text(stringResource(R.string.list_picker_saving))
                    ListPickerState.Step.Failed -> Text(
                        stringResource(state.failure ?: R.string.load_failed_short),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                    ListPickerState.Step.Ready -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        item { field(Modifier.fillMaxWidth().padding(bottom = 8.dp)) }
                        results()
                    }
                }
            },
            confirmButton = {
                if (state.step == ListPickerState.Step.Failed) {
                    TextButton(onClick = { scope.launch { state.reload() } }) { Text(stringResource(R.string.list_picker_reload)) }
                } else if (state.step == ListPickerState.Step.Ready) {
                    create()
                }
            },
            dismissButton = cancel,
        )
    }
}
