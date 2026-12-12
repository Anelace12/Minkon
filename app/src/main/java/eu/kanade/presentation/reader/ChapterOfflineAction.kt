package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.download.DownloadUiState
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.ui.ConfirmDownloadAgain
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private data class ChapterDownload(
    val state: DownloadUiState,
    val entry: KomgaDownloadEntry? = null,
)

/** The reader downloads whole Komga books. Mihon's per-page queue actions do not apply. */
@Composable
internal fun ChapterOfflineAction(
    partition: String,
    bookId: String,
    title: String,
    download: (KomgaDownloadEntry?) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val store = remember(partition) { KomgaDownloadStore(context, partition) }
    val status by produceState<ChapterDownload?>(null, store, bookId) {
        store.activeBookIds.map { bookId in it }.distinctUntilChanged().collect { active ->
            value = if (active) ChapterDownload(DownloadUiState.DOWNLOADING) else withContext(Dispatchers.IO) {
                val entry = store.getStatus(bookId)
                ChapterDownload(store.downloadState(entry), entry?.takeIf { it.status == "completed" })
            }
        }
    }
    var replace by remember(store, bookId) { mutableStateOf<KomgaDownloadEntry?>(null) }
    replace?.let { item ->
        ConfirmDownloadAgain(
            title = title,
            enabled = status?.entry == item,
            onDismiss = { replace = null },
            onConfirm = {
                replace = null
                if (!store.isActive(bookId)) download(item)
            },
        )
    }

    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        when (status?.state) {
            null -> Unit
            DownloadUiState.QUEUED, DownloadUiState.DOWNLOADING -> {
                Icon(Icons.Outlined.HourglassEmpty, stringResource(R.string.download_active_named, title))
            }
            DownloadUiState.DOWNLOADED -> IconButton(onClick = { replace = status?.entry }) {
                Icon(Icons.Filled.CheckCircle, stringResource(R.string.download_again_named, title))
            }
            DownloadUiState.UNAVAILABLE, DownloadUiState.ERROR -> IconButton(onClick = {
                val previous = status?.entry
                if (previous != null) replace = previous else if (!store.isActive(bookId)) download(null)
            }) {
                Icon(Icons.Filled.Refresh, stringResource(R.string.download_retry_named, title))
            }
            DownloadUiState.NONE -> IconButton(onClick = { if (!store.isActive(bookId)) download(null) }) {
                Icon(Icons.Filled.Download, stringResource(R.string.download_start_named, title))
            }
        }
    }
}
