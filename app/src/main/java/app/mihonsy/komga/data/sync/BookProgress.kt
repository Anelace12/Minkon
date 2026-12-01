package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.readerScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.TimeUnit

@Serializable
data class Position(val page: Int = 0, val completed: Boolean = false) {
    companion object {
        fun from(book: BookDto) = book.readProgress?.let { Position(it.page, it.completed) } ?: Position()
    }
}

// Komga stores a completed book at its last page, even when the reader is revisiting an earlier page.
private fun Position.matchesProgress(other: Position?): Boolean =
    other != null && completed == other.completed && (completed || page == other.page)

internal enum class KomgaProgressSyncStatus { Pending, Conflict }

@Serializable
data class BookProgress(
    val baseline: Position? = null,
    val pending: Position? = null,
    val conflict: Position? = null,
    val sending: Position? = null,
) {
    internal val syncStatus: KomgaProgressSyncStatus?
        get() = when {
            pending == null -> null
            conflict != null -> KomgaProgressSyncStatus.Conflict
            else -> KomgaProgressSyncStatus.Pending
        }

    fun observe(remote: Position): BookProgress = when {
        pending == null || (pending.matchesProgress(remote) && (sending == null || sending.matchesProgress(remote))) ->
            BookProgress(baseline = remote)
        sending?.matchesProgress(remote) == true -> copy(baseline = remote, sending = null, conflict = null)
        pending.matchesProgress(baseline) && sending == null -> BookProgress(baseline = remote)
        baseline?.matchesProgress(remote) == true || (baseline == null && remote == Position()) ->
            copy(baseline = remote, conflict = null)
        else -> copy(conflict = remote)
    }

    internal fun clearCompletedConflict(): BookProgress {
        val remote = conflict ?: return this
        return if (remote.completed && pending?.completed == true) BookProgress(baseline = remote) else this
    }
}

class ProgressJournal(private val context: Context) {
    private val prefs = context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE)


    fun read(key: String): BookProgress = synchronized(lock) {
        val raw = prefs.getString(key, null) ?: return@synchronized BookProgress()
        val entry = runCatching { json.decodeFromString<BookProgress>(raw) }.getOrNull()
            ?: return@synchronized BookProgress()
        if (entry.sending != null) {
            // Migrate the short-lived candidate format when encountered, including conflicted rows.
            put(key, entry)
            return@synchronized entry.clearCompletedConflict()
        }
        if (entry.pending == null) return@synchronized entry
        val marker = prefs.getString(SENDING_PREFIX + key, null)
        val sending = marker?.let { runCatching { json.decodeFromString<BookProgress>(it).baseline }.getOrNull() }
        entry.copy(sending = sending).clearCompletedConflict()
    }

    internal fun observeSyncStatus(keys: Set<String>): Flow<Map<String, KomgaProgressSyncStatus>> {
        if (keys.isEmpty()) return flowOf(emptyMap())
        return callbackFlow {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key in keys) trySend(Unit)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(Unit)
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }.conflate().map {
            keys.mapNotNull { key -> read(key).syncStatus?.let { key to it } }.toMap()
        }.distinctUntilChanged().flowOn(Dispatchers.IO)
    }

    private fun put(key: String, entry: BookProgress) {
        val edit = prefs.edit().putString(key, json.encodeToString(entry.copy(sending = null)))
        val marker = SENDING_PREFIX + key
        if (entry.sending == null) {
            edit.remove(marker)
        } else {
            // The 0.3.0 scanner strictly decodes every value and skips baseline-only entries.
            edit.putString(marker, json.encodeToString(BookProgress(baseline = entry.sending)))
        }
        edit.apply()
    }

    /** Seed adjacent chapters before the reader can open them directly. */
    fun seed(key: String, position: Position) = synchronized(lock) {
        if (!prefs.contains(key)) put(key, BookProgress(baseline = position))
    }

    /** Batch-seed multiple chapters in a single SharedPreferences transaction. */
    fun seedAll(entries: Map<String, Position>) = synchronized(lock) {
        if (entries.isEmpty()) return@synchronized
        var editor: SharedPreferences.Editor? = null
        for ((key, position) in entries) {
            if (!prefs.contains(key)) {
                val e = editor ?: prefs.edit().also { editor = it }
                e.putString(key, json.encodeToString(BookProgress(baseline = position)))
            }
        }
        editor?.apply()
    }

    fun observed(key: String, remote: Position): BookProgress = synchronized(lock) {
        read(key).observe(remote).also { put(key, it) }
    }

    fun record(key: String, position: Position, scheduleNow: Boolean = true) = synchronized(lock) {
        val before = read(key)
        if ((before.pending ?: before.baseline)?.matchesProgress(position) == true) {
            if (scheduleNow && before.pending != null && before.conflict == null) {
                schedule(key, ExistingWorkPolicy.KEEP)
            }
            return@synchronized
        }
        put(key, before.copy(pending = position))
        if (scheduleNow && before.conflict == null) {
            schedule(key, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    }

    /** Schedule sync immediately for any un-synced pending edit on this book (e.g., on reader pause/exit). */
    fun flushPending(key: String) = synchronized(lock) {
        val entry = read(key)
        if (entry.pending != null && entry.conflict == null) {
            schedule(key, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    }

    fun resolve(key: String, remote: Position, useLocal: Boolean) = synchronized(lock) {
        val before = read(key)
        if (before.conflict != remote) return@synchronized
        if (useLocal) {
            put(key, before.copy(baseline = remote, conflict = null))
            schedule(key)
        } else {
            put(key, BookProgress(baseline = remote))
        }
    }

    fun beginSend(key: String, position: Position): Boolean = synchronized(lock) {
        val entry = read(key)
        if (entry.pending != position || entry.conflict != null) return@synchronized false
        put(key, entry.copy(sending = position))
        true
    }

    fun sent(key: String, position: Position) = synchronized(lock) {
        val after = read(key)
        if (after.sending != position) return@synchronized
        put(key, after.copy(baseline = position, sending = null, pending = after.pending?.takeUnless { it.matchesProgress(position) }))
    }

    /** Recover from process termination between persisting an edit and enqueueing its worker. */
    fun resumePending() {
        val keys = synchronized(lock) {
            val entries = prefs.all
            // Clean up metadata from pre-release builds so older readers see only journal entries.
            val metadata = entries.keys.filter { it.startsWith("__") }
            if (metadata.isNotEmpty()) {
                val editor = prefs.edit()
                metadata.forEach { editor.remove(it) }
                editor.apply()
            }
            entries.keys.filterNot { it.startsWith("__") || it.startsWith(SENDING_PREFIX) }
        }
        for (key in keys) {
            val entry = read(key)
            if (entry.pending != null && entry.conflict == null) schedule(key, ExistingWorkPolicy.KEEP)
        }
    }

    private fun schedule(key: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val work = OneTimeWorkRequestBuilder<KomgaProgressWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(2, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
            .setInputData(workDataOf("book" to key)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(key, policy, work)
    }

    companion object {
        private const val SENDING_PREFIX = "sending/"
        private val lock = Any()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

internal const val MAX_PROGRESS_SYNC_ATTEMPTS = 4

internal fun shouldDropKomgaProgressRetry(error: Throwable, runAttemptCount: Int): Boolean = when {
    error is KomgaAuthException -> true
    error is KomgaException && error.statusCode in 400..499 && error.statusCode != 408 && error.statusCode != 429 -> true
    else -> runAttemptCount >= MAX_PROGRESS_SYNC_ATTEMPTS
}

class KomgaProgressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val key = inputData.getString("book") ?: return Result.failure()
        val partition = key.substringAfter("komga://book/").substringBefore('/')
        val connection = KomgaPreferences(applicationContext).connections().firstOrNull { it.readerScope() == partition }
            ?: return Result.success()
        val client = KomgaApiClient(connection)
        val journal = ProgressJournal(applicationContext)
        return try {
            syncKomgaProgress(key, journal, client)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (shouldDropKomgaProgressRetry(e, runAttemptCount)) Result.failure() else Result.retry()
        }
    }
}

internal suspend fun syncKomgaProgress(key: String, journal: ProgressJournal, client: KomgaApiClient) {
    val id = key.substringAfterLast('/')
    while (journal.read(key).pending != null) {
        val remote = Position.from(client.getBook(id))
        val merged = journal.observed(key, remote)
        val page = merged.pending ?: break
        if (merged.conflict != null) break
        if (!journal.beginSend(key, page)) continue
        client.updateReadProgress(id, page.page, page.completed)
        journal.sent(key, page)
    }
}
