package app.mihonsy.komga.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.download.DownloadUiState
import app.mihonsy.komga.data.sync.KomgaProgressSyncStatus
import eu.kanade.tachiyomi.R

@Composable
internal fun SeriesVolumeMarker(label: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.onSurface,
        contentColor = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun SeriesResumeActions(
    shelf: SeriesShelfSummary,
    seriesTitle: String,
    download: DownloadUiState?,
    sync: KomgaProgressSyncStatus?,
    opening: Boolean,
    onLocate: () -> Unit,
    onOpen: () -> Unit,
) {
    val book = shelf.target ?: return
    val position = shelf.position ?: return
    val action = when {
        opening -> R.string.loading_opening
        (book.readProgress?.page ?: 0) > 0 -> R.string.dashboard_resume
        shelf.read > 0 -> R.string.ui_next_volume
        else -> R.string.ui_start_series
    }
    val downloadLabel = when (download) {
        DownloadUiState.NONE -> stringResource(R.string.dashboard_not_downloaded)
        DownloadUiState.QUEUED -> stringResource(R.string.series_detail_queued)
        DownloadUiState.DOWNLOADING -> stringResource(R.string.ui_download_busy)
        DownloadUiState.DOWNLOADED -> stringResource(R.string.dashboard_downloaded)
        DownloadUiState.UNAVAILABLE -> stringResource(R.string.dashboard_file_unavailable)
        DownloadUiState.ERROR -> stringResource(R.string.series_detail_failed)
        null -> null // The local download index is still loading.
    }
    val detail = listOfNotNull(
        bookProgressLabel(book),
        when (sync) {
            KomgaProgressSyncStatus.Conflict -> stringResource(R.string.dashboard_recent_sync_conflict)
            KomgaProgressSyncStatus.Pending -> stringResource(R.string.dashboard_recent_not_synced)
            null -> null
        },
        downloadLabel,
        stringResource(R.string.series_detail_position, position, shelf.total),
    ).joinToString(" · ")

    val details: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                book.titledWithNumber(seriesTitle),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
    val buttons: @Composable () -> Unit = {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            OutlinedButton(
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                onClick = onLocate,
            ) { Text(stringResource(R.string.ui_locate_volume)) }
            Button(
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                enabled = !opening,
                onClick = onOpen,
            ) { Text(stringResource(action)) }
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        if (maxWidth >= 490.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                details(Modifier.weight(1f))
                buttons()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                details(Modifier.fillMaxWidth())
                buttons()
            }
        }
    }
}
