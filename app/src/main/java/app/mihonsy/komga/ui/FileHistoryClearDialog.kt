package app.mihonsy.komga.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.R
import tachiyomi.domain.history.model.LocalHistoryItem

internal enum class FileHistoryRange(val label: Int, private val days: Int) {
    DAY(R.string.local_history_clear_1d, 1),
    THREE_DAYS(R.string.local_history_clear_3d, 3),
    WEEK(R.string.local_history_clear_1w, 7),
    MONTH(R.string.local_history_clear_1m, 30),
    ALL(R.string.local_history_clear_all, 0),
    ;

    fun includes(readAt: Long?, now: Long): Boolean =
        readAt != null && readAt > 0 && (this == ALL || readAt < now - days * 86_400_000L)
}

@Composable
internal fun FileHistoryClearDialog(
    items: List<LocalHistoryItem>,
    onDismiss: () -> Unit,
    onConfirm: (List<LocalHistoryItem>) -> Unit,
) {
    // Freeze the preview while the dialog is open. SQL also checks that each record is unchanged.
    val snapshot = remember { items }
    val now = remember { System.currentTimeMillis() }
    var range by remember { mutableStateOf<FileHistoryRange?>(null) }
    val targets = remember(range) {
        snapshot.filter { range?.includes(it.readAt?.time, now) == true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.local_history_clear)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.file_history_scope), Modifier.padding(bottom = 8.dp))
                Column(Modifier.selectableGroup()) {
                    for (option in FileHistoryRange.entries) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(range == option, role = Role.RadioButton) { range = option },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = range == option, onClick = null)
                            Text(stringResource(option.label), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = targets.isNotEmpty(), onClick = { onConfirm(targets) }) {
                Text(stringResource(R.string.file_history_confirm, targets.size))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.local_history_cancel)) }
        },
    )
}
