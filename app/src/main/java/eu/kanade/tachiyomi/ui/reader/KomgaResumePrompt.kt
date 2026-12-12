package eu.kanade.tachiyomi.ui.reader

import android.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.loader.canRetryKomgaRead
import eu.kanade.tachiyomi.ui.reader.loader.komgaForegroundAttempts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** Owned by the reader ViewModel. A new Activity must not undo a "Later" decision. */
internal class KomgaResumeSession {
    val deferred = MutableStateFlow<Set<String>>(emptySet())
    val conflictKey = MutableStateFlow<String?>(null)
    val failedCheck = MutableStateFlow<String?>(null)
    val retry = MutableStateFlow(0L)
    val showing = MutableStateFlow(false)

    fun defer(key: String) = deferred.update { it + key }
    fun reopen(key: String) = deferred.update { it - key }
}

/** A foreground check starts after a committed page, including on downloaded chapters. */
internal fun ReaderActivity.observeKomgaResume(jump: (Int) -> Unit) {
    lifecycleScope.launch {
        val session = viewModel.komgaResume
        repeatOnLifecycle(Lifecycle.State.RESUMED) {
            combine(viewModel.state, viewModel.komgaResumeBook) { state, committed ->
                committed?.takeIf { state.currentChapter?.chapter?.url == it && state.viewer != null }
            }.distinctUntilChanged().collectLatest { key ->
                if (key == null || '/' !in key.removePrefix(KomgaSource.BOOK_URL_PREFIX)) return@collectLatest
                coroutineScope {
                    val journal = ProgressJournal(applicationContext)
                    launch {
                        var lastRetry = session.retry.value
                        combine(
                            viewModel.komgaConnectionState.map { it.network }.distinctUntilChanged(),
                            session.retry,
                            ::Pair,
                        ).collectLatest { (network, request) ->
                            val manual = request != lastRetry
                            lastRetry = request
                            val checked = (network != null || manual) && checkRemotePosition(key, journal, manual)
                            session.failedCheck.value = if (checked) null else key
                        }
                    }
                    val conflicts = journal.conflicts(key).onEach { session.conflictKey.value = if (it != null) key else null }
                    combine(conflicts, session.deferred, viewModel.state, hudEditorVisible) { entry, deferred, state, hud ->
                        entry?.takeIf {
                            key !in deferred && !hud && state.dialog == null && !state.menuVisible &&
                                state.currentChapter?.chapter?.url == key && state.viewer != null &&
                                !state.isLoadingAdjacentChapter
                        }
                    }.distinctUntilChanged().collectLatest prompt@{ entry ->
                        val remote = entry?.conflict ?: return@prompt
                        val local = entry.pending ?: return@prompt
                        val pages = viewModel.state.value.totalPages
                        val target = remote.resumeIndex(pages)
                        session.showing.value = true
                        val useLocal = try {
                            chooseResumePosition(local, remote, target != null)
                        } finally {
                            session.showing.value = false
                        }
                        if (useLocal == null) {
                            session.defer(key)
                            return@prompt
                        }
                        val current = viewModel.state.value
                        if (current.currentChapter?.chapter?.url != key || current.totalPages != pages ||
                            current.viewer == null || isFinishing || isDestroyed
                        ) return@prompt
                        if (useLocal) {
                            if (journal.resolve(key, entry, useLocal = true)) local.resumeIndex(pages)?.let(jump)
                        } else if (target != null && journal.read(key) == entry) {
                            session.defer(key)
                            viewModel.requestServerPage(key, entry, target, jump)
                        }
                    }
                }
            }
        }
    }
}

internal fun Position.resumeIndex(totalPages: Int): Int? = when {
    totalPages <= 0 || page !in 0..totalPages -> null
    completed -> totalPages - 1
    else -> (page - 1).coerceAtLeast(0)
}

internal suspend fun retryResumeCheck(check: suspend () -> Boolean): Boolean {
    for (wait in komgaForegroundAttempts) {
        delay(wait)
        try {
            return check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (!error.canRetryKomgaRead()) return false
        }
    }
    return false
}

private suspend fun ReaderActivity.checkRemotePosition(key: String, journal: ProgressJournal, manual: Boolean): Boolean =
    withContext(Dispatchers.IO) {
        retryResumeCheck {
            val partition = key.removePrefix(KomgaSource.BOOK_URL_PREFIX).substringBefore('/')
            val connection = KomgaPreferences(applicationContext).connections()
                .firstOrNull { it.readerScope() == partition } ?: error("Source unavailable")
            val client = KomgaApiClient(connection)
            val id = key.substringAfterLast('/')
            require(client.bookUrl(id) == key)
            // A worker owns its PATCH cycle. New edits during a GET have their own queued review.
            val before = journal.read(key)
            if (before.sending != null) {
                if (manual) journal.flushPending(key)
                return@retryResumeCheck false
            }
            val book = client.getBook(id, cancelThroughBody = true)
            currentCoroutineContext().ensureActive()
            require(book.id == id)
            journal.review(key, before, Position.from(book)) != null
        }
    }

private suspend fun ReaderActivity.chooseResumePosition(local: Position, remote: Position, canJump: Boolean): Boolean? {
    fun label(position: Position) = when {
        position.completed -> getString(R.string.resume_completed)
        position.page == 0 -> getString(R.string.resume_unread)
        else -> getString(R.string.resume_page, position.page)
    }
    var dialog: AlertDialog? = null
    try {
        return suspendCancellableCoroutine { result ->
            val message = getString(R.string.resume_difference, label(local), label(remote)) +
                if (canJump) "" else "\n" + getString(R.string.resume_invalid_page)
            dialog = AlertDialog.Builder(this)
                .setTitle(R.string.resume_title)
                .setMessage(message)
                .setPositiveButton(R.string.resume_keep_local) { _, _ -> result.resume(true) }
                .apply {
                    if (canJump) setNegativeButton(R.string.resume_use_server) { _, _ -> result.resume(false) }
                }
                .setNeutralButton(R.string.resume_later) { _, _ -> result.resume(null) }
                .setOnCancelListener { result.resume(null) }
                .show()
        }
    } finally {
        dialog?.dismiss()
    }
}
