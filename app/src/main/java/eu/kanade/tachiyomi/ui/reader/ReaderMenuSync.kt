package eu.kanade.tachiyomi.ui.reader

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import app.mihonsy.komga.data.sync.KomgaProgressSyncStatus
import app.mihonsy.komga.data.sync.ProgressJournal
import eu.kanade.tachiyomi.R

internal enum class ReaderMenuSync(@StringRes val label: Int, val enabled: Boolean = true) {
    Review(R.string.resume_review),
    Pending(R.string.reader_sync_pending),
    Offline(R.string.reader_sync_offline, false),
    Sending(R.string.reader_sync_sending, false),
    Failed(R.string.reader_sync_failed),
    RetryCheck(R.string.resume_retry),
}

internal fun readerMenuSync(
    status: KomgaProgressSyncStatus?,
    online: Boolean,
    retrying: Boolean,
    failedUpload: Boolean,
    failedCheck: Boolean,
): ReaderMenuSync? = when {
    status == KomgaProgressSyncStatus.Conflict -> ReaderMenuSync.Review
    retrying -> ReaderMenuSync.Sending
    status == KomgaProgressSyncStatus.Pending -> when {
        !online -> ReaderMenuSync.Offline
        failedUpload -> ReaderMenuSync.Failed
        else -> ReaderMenuSync.Pending
    }
    online && failedCheck -> ReaderMenuSync.RetryCheck
    else -> null
}

@Composable
internal fun ReaderActivity.menuSync(state: ReaderViewModel.State): ReaderMenuSync? {
    if (!state.menuVisible || state.viewer == null || state.isLoadingAdjacentChapter) return null
    val url = state.currentChapter?.chapter?.url ?: return null
    // Only non-incognito Komga sessions publish a committed key, including the account scope.
    val committed by viewModel.komgaResumeBook.collectAsState()
    if (committed != url) return null
    return key(url) {
        val statuses by remember(url) {
            ProgressJournal(applicationContext).observeSyncStatus(setOf(url))
        }.collectAsState(initial = null)
        val session = viewModel.komgaResume
        val failedCheck by session.failedCheck.collectAsState()
        val failedUpload by session.failedUpload.collectAsState()
        val retrying by session.retrying.collectAsState()
        val connection by viewModel.komgaConnectionState.collectAsState()
        statuses?.let {
            readerMenuSync(
                status = it[url],
                online = connection.network != null,
                retrying = retrying == url,
                failedUpload = failedUpload == (url to state.currentPage),
                failedCheck = failedCheck == url,
            )
        }
    }
}
