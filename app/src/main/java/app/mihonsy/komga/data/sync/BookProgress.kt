package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.mihonsy.komga.data.KomgaApiClient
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
) {
    internal val syncStatus: KomgaProgressSyncStatus?
        get() = when {
            pending == null -> null
            conflict != null -> KomgaProgressSyncStatus.Conflict
            else -> KomgaProgressSyncStatus.Pending
        }

    fun observe(remote: Position): BookProgress = when {
        pending == null || pending.matchesProgress(remote) || pending.matchesProgress(baseline) ->
            BookProgress(baseline = remote)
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

    fun read(key: String): BookProgress = prefs.getString(key, null)?.let {
        Json.decodeFromString<BookProgress>(it).clearCompletedConflict()
    } ?: BookProgress()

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
        prefs.edit().putString(key, Json.encodeToString(entry)).apply()
    }

    /** Seed adjacent chapters before the reader can open them directly. */
    fun seed(key: String, position: Position) = synchronized(lock) {
        if (!prefs.contains(key)) put(key, BookProgress(baseline = position))
    }

    fun observed(key: String, remote: Position): BookProgress = synchronized(lock) {
        read(key).observe(remote).also { put(key, it) }
    }

    fun record(key: String, position: Position) = synchronized(lock) {
        val before = read(key)
        if ((before.pending ?: before.baseline)?.matchesProgress(position) == true) return@synchronized
        put(key, before.copy(pending = position))
        if (before.pending == null) schedule(key)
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

    fun sent(key: String, position: Position) = synchronized(lock) {
        val after = read(key)
        put(key, after.copy(baseline = position, pending = after.pending?.takeUnless { it.matchesProgress(position) }))
    }

    /** Recover from process termination between persisting an edit and enqueueing its worker. */
    fun resumePending() {
        for (key in prefs.all.keys) {
            val entry = read(key)
            if (entry.pending != null && entry.conflict == null) schedule(key, ExistingWorkPolicy.KEEP)
        }
    }

    private fun schedule(key: String, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
        val work = OneTimeWorkRequestBuilder<KomgaProgressWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(2, TimeUnit.SECONDS)
            .setInputData(workDataOf("book" to key)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(key, policy, work)
    }

    companion object {
        private val lock = Any()
    }
}

class KomgaProgressWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val key = inputData.getString("book") ?: return Result.failure()
        val partition = key.substringAfter("komga://book/").substringBefore('/')
        val connection = KomgaPreferences(applicationContext).connections().firstOrNull { it.readerScope() == partition }
            ?: return Result.success()
        val client = KomgaApiClient(connection)
        val journal = ProgressJournal(applicationContext)
        val id = key.substringAfterLast('/')
        return try {
            while (journal.read(key).pending != null) {
                val remote = Position.from(client.getBook(id))
                val merged = journal.observed(key, remote)
                val page = merged.pending ?: break
                if (merged.conflict != null) break
                client.updateReadProgress(id, page.page, page.completed)
                journal.sent(key, page)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
