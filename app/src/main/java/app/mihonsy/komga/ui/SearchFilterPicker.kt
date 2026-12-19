package app.mihonsy.komga.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Scoped to one picker in a single search. Only null means no successful response yet. */
internal class SearchFilterOptions<T> {
    var items by mutableStateOf<List<T>?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failure by mutableStateOf<Int?>(null)
        private set

    suspend fun load(fetch: suspend () -> List<T>) {
        if (loading || items != null) return
        loading = true
        failure = null
        try {
            val result = fetch()
            currentCoroutineContext().ensureActive()
            items = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            failure = shelfFailureMessage(error)
        } finally {
            loading = false
        }
    }
}

@Composable
internal fun <T> SearchFilterPicker(
    title: String,
    selected: List<T>,
    fetch: suspend () -> List<T>,
    label: (T) -> String,
    onApply: (List<T>) -> Unit,
) {
    // EmbeddedSearch is keyed by account and library. Keep one request alive if
    // the dialog briefly closes, and cancel it when that search leaves composition.
    val options = remember { SearchFilterOptions<T>() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    fun load() { scope.launch { options.load(fetch) } }
    FilterChip(
        selected = open || selected.isNotEmpty(),
        onClick = {
            focus.clearFocus()
            open = true
            load()
        },
        label = { Text(if (selected.isEmpty()) title else "$title (${selected.size})") },
        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
    )
    if (!open) return

    // Commit the complete choice once, so selecting several tags cannot start
    // a series search and cover downloads behind the dialog on every tap.
    var draft by remember { mutableStateOf(selected) }
    val entries = options.items
    val error = options.failure
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            when {
                error != null -> Text(
                    stringResource(error),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
                entries == null -> Text(stringResource(R.string.shelf_loading))
                entries.isEmpty() -> Text(stringResource(R.string.no_match_results))
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(entries) { entry ->
                        val checked = entry in draft
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(checked, role = Role.Checkbox) {
                                    draft = if (it) draft + entry else draft - entry
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null)
                            Text(label(entry))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (error != null) {
                TextButton(onClick = ::load) { Text(stringResource(R.string.retry)) }
            } else if (!entries.isNullOrEmpty()) {
                TextButton(onClick = { onApply(draft); open = false }) { Text(stringResource(R.string.done)) }
            }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) }
        },
    )
}
