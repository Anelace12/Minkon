package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker.Result as WorkResult
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.readerScope
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class Position(val page: Int = 0, val completed: Boolean = false) {
    companion object {
        fun from(book: BookDto) = book.readProgress?.let { Position(it.page, it.completed) } ?: Position()
    }
}

/** Finishing an older copy is evidence for its own final page only. Do not reopen an
 * already completed book, or infer a different edition when the page count is unknown. */
internal fun Position.forServerPageCount(pages: Int, alreadyCompleted: Boolean): Position =
    if (completed && !alreadyCompleted && pages > 0 && page != pages) copy(completed = false) else this

// Komga stores a completed book at its last page, even when the reader is revisiting an earlier page.
private fun Position.matchesProgress(other: Position?): Boolean =
    other != null && completed == other.completed && (completed || page == other.page)

internal enum class KomgaProgressSyncStatus { Pending, Conflict }

internal enum class MarkOutcome { Applied, Blocked, Stopped, AcceptedWithLocalChange }

@Serializable
data class BookProgress(
    val baseline: Position? = null,
    val pending: Position? = null,
    val conflict: Position? = null,
    val sending: Position? = null,
    // Loading a series also caches its unopened neighbours. That is not a local reading event.
    val catalogOnly: Boolean = false,
) {
    internal val localPosition: Position?
        get() = pending ?: baseline?.takeIf { !catalogOnly && (it.page > 0 || it.completed) }

    // A successful "mark unread" also leaves a zero-page catalogue hint. It deliberately
    // suppresses older chapter history until a new catalogue result or rendered page arrives.
    internal val openingPosition: Position?
        get() = localPosition ?: baseline?.takeIf { catalogOnly }

    // Once the directory has been seeded, an intervening manual mark may have superseded
    // its response, even for a book not previously in the reader's chapter list.
    internal fun seededCataloguePosition(remote: Position): Position =
        baseline?.takeIf { catalogOnly } ?: remote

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
        // A different server edit ends reconciliation of the old PATCH. If
        // that page appears again later it is a new choice, not a receipt.
        else -> copy(conflict = remote, sending = null)
    }

    // A read gives us evidence for a choice. It cannot replace a rendered local position,
    // even when it happens to equal the last acknowledged server position.
    internal fun review(remote: Position): BookProgress {
        val local = localPosition ?: return BookProgress(baseline = remote, catalogOnly = true)
        if (sending == null && !local.matchesProgress(remote) &&
            (conflict != null || pending == null || pending.matchesProgress(baseline))
        ) {
            return copy(pending = local, conflict = remote)
        }
        return observe(remote)
    }

    internal fun clearCompletedConflict(): BookProgress {
        val remote = conflict ?: return this
        return if (remote.completed && pending?.completed == true) BookProgress(baseline = remote) else this
    }
}

internal const val PROGRESS_WORK_DELAY_MS = 2_000L

class ProgressJournal(private val context: Context) {
    private val prefs = context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE)


    fun read(key: String): BookProgress = synchronized(lock) {
        val raw = prefs.getString(key, null) ?: return@synchronized BookProgress()
        val entry = runCatching { json.decodeFromString<BookProgress>(raw) }.getOrNull()
            ?: return@synchronized BookProgress()
        if (entry.conflict != null) {
            // Earlier versions kept stale PATCH markers on conflicts, which
            // suppressed the reader's next foreground check indefinitely.
            val settled = entry.copy(sending = null).clearCompletedConflict()
            if (entry.sending != null || prefs.contains(SENDING_PREFIX + key)) put(key, settled)
            return@synchronized settled
        }
        if (entry.sending != null) {
            // Migrate the short-lived candidate format when encountered.
            put(key, entry)
            return@synchronized entry
        }
        if (entry.pending == null) return@synchronized entry
        val marker = prefs.getString(SENDING_PREFIX + key, null)
        val sending = marker?.let { runCatching { json.decodeFromString<BookProgress>(it).baseline }.getOrNull() }
        entry.copy(sending = sending)
    }

    private fun changes(keys: Set<String>): Flow<Unit> =
        callbackFlow {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key in keys) trySend(Unit)
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            trySend(Unit)
            awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }.conflate()

    internal fun conflicts(key: String): Flow<BookProgress?> = changes(setOf(key)).map {
        read(key).takeIf { it.syncStatus == KomgaProgressSyncStatus.Conflict }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    internal fun observeBook(key: String): Flow<BookProgress> = changes(setOf(key))
        .map { read(key) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    internal fun observeSyncStatus(keys: Set<String>): Flow<Map<String, KomgaProgressSyncStatus>> {
        if (keys.isEmpty()) return flowOf(emptyMap())
        return changes(keys).map {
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

    internal class CatalogueRead(val prefix: String) {
        val superseded = mutableSetOf<String>()
        val deliveries = mutableMapOf<String, Delivery>()
    }

    internal class Delivery {
        private val replaced = mutableSetOf<Int>()
        private var latest: Position? = null

        fun acknowledge(baseline: Position?, confirmed: Position) {
            // A reader can upload multiple pages while a shelf GET resolves titles.
            // Stop at a discontinuity (e.g. a remote edit or an explicit mark).
            if (latest != baseline) replaced.clear()
            baseline?.let { replaced.add(it.page) }
            latest = confirmed
        }

        fun covers(baseline: Position?, remotePage: Int): Boolean =
            baseline != null && baseline == latest && remotePage in replaced
    }

    // Keep confirmations only for overlapping reads, never for a later refresh.
    private fun noteDelivery(key: String, baseline: Position?, confirmed: Position) {
        for (request in catalogueReads) {
            if (key.startsWith(request.prefix)) request.deliveries.getOrPut(key, ::Delivery).acknowledge(baseline, confirmed)
        }
    }

    internal data class RecentSnapshot(
        val opening: Position?,
        val upload: Position?,
        val checking: Position?,
        val refreshedFrom: Position? = null,
    )

    internal fun recentSnapshot(
        key: String,
        request: CatalogueRead,
        remotePage: Int?,
        refreshHint: Boolean = false,
    ): RecentSnapshot = synchronized(lock) {
        val current = read(key)
        // A chapter from older versions can have real history without a journal entry.
        // Only advance a known catalogue hint, under the same lock as marks and newer GETs.
        val previous = current.baseline
        if (refreshHint && remotePage != null && remotePage > 0 &&
            previous != null && current.catalogOnly && current.localPosition == null &&
            current.conflict == null && current.sending == null &&
            request in catalogueReads && key.startsWith(request.prefix) && key !in request.superseded
        ) {
            val next = Position(remotePage)
            seedAll(mapOf(key to next), request)
            return@synchronized RecentSnapshot(next, null, null, refreshedFrom = previous)
        }
        val replaced = remotePage != null && (
            current.pending != null && current.baseline?.page == remotePage ||
                request.deliveries[key]?.covers(current.baseline, remotePage) == true
            )
        RecentSnapshot(
            opening = current.localPosition,
            upload = current.localPosition.takeIf { replaced },
            checking = current.pending.takeIf { current.conflict == null },
        )
    }

    /** The keys are unknown until pagination finishes. Track successful marks and fresher
     * responses only while competing reads are in flight. No lock spans IO. */
    internal suspend fun <T> withCatalogueRead(prefix: String, load: suspend (CatalogueRead) -> T): T {
        val request = CatalogueRead(prefix)
        synchronized(lock) { catalogueReads.add(request) }
        try {
            return load(request)
        } finally {
            synchronized(lock) { catalogueReads.remove(request) }
        }
    }

    /** Refresh catalogue hints without overwriting a rendered page, conflict or in-flight upload. */
    fun seedAll(entries: Map<String, Position>) = seedAll(entries, null)

    /** A previously displayed shelf may fill a gap, never replace a newer hint or mark. */
    internal fun seedCachedShelf(entries: Map<String, Position>) = synchronized(lock) {
        seedAll(entries.filterKeys { !prefs.contains(it) }, null)
    }

    internal fun seedAll(
        entries: Map<String, Position>,
        request: CatalogueRead?,
        rememberUnread: Boolean = false,
    ) = synchronized(lock) {
        if (entries.isEmpty()) return@synchronized
        if (request != null) {
            // A later GET for a tapped book may finish in the middle of directory pagination.
            // Invalidate only older reads and only for these keys, even for an unchanged value.
            for (older in catalogueReads) {
                if (older === request) break
                if (older.prefix == request.prefix) older.superseded.addAll(entries.keys)
            }
        }
        var editor: SharedPreferences.Editor? = null
        for ((key, position) in entries) {
            if (request != null && (!key.startsWith(request.prefix) || key in request.superseded)) continue
            if (prefs.contains(key)) {
                val previous = read(key)
                // Old versions stored page zero for an unread neighbour. Page one is a real page.
                if (previous.baseline == null || previous.localPosition != null || previous.conflict != null ||
                    previous.sending != null ||
                    (previous.baseline == position && (previous.catalogOnly || !rememberUnread))
                ) continue
            } else if (!rememberUnread && position.page == 0 && !position.completed) {
                // An absent hint already means unread. Avoid writing thousands of empty rows.
                continue
            }
            val e = editor ?: prefs.edit().also { editor = it }
            e.putString(key, json.encodeToString(BookProgress(baseline = position, catalogOnly = true)))
        }
        editor?.apply()
    }

    /** Compare with the snapshot taken before the GET. Never merge a response into a newer edit. */
    internal fun review(
        key: String,
        expected: BookProgress,
        remote: Position,
        pageCount: Int = 0,
    ): BookProgress? = synchronized(lock) {
        if (read(key) != expected) return@synchronized null
        // A queued offline edit may have reached the end of a different edition. Correct it
        // before normal reconciliation so an unchanged server page does not cause a prompt.
        val pending = expected.pending?.forServerPageCount(pageCount, remote.completed)
        // The previous PATCH may have lost its response. A GET confirming the same actual
        // page in a longer edition also confirms that the old completion bit did not stick.
        val sending = expected.sending?.let {
            if (it.completed && !remote.completed && it.page == remote.page && it.page in 1 until pageCount) remote else it
        }
        val checked = expected.copy(pending = pending, sending = sending)
        checked.review(remote).also {
            if (it != expected) put(key, it)
            // A GET can confirm the previous PATCH while a later page is pending.
            if ((sending?.matchesProgress(remote) == true && it.sending == null) ||
                (pending?.matchesProgress(remote) == true && it.pending == null)
            ) noteDelivery(key, checked.baseline, remote)
        }
    }

    fun record(key: String, position: Position, scheduleNow: Boolean = true) = synchronized(lock) {
        val before = read(key)
        if ((before.pending ?: before.baseline)?.matchesProgress(position) == true) {
            if (before.catalogOnly) put(key, before.copy(catalogOnly = false))
            if (scheduleNow && before.pending != null && before.conflict == null) {
                schedule(key, ExistingWorkPolicy.KEEP)
            }
            return@synchronized
        }
        // A second catalogue load can finish between selecting page 6 and actually seeing it.
        // A new hint (e.g. 18) is not permission to overwrite 18 with 6. Reconcile by GET.
        val pending = if (before.catalogOnly) BookProgress(pending = position)
            else before.copy(pending = position)
        put(key, pending)
        if (scheduleNow && before.conflict == null) {
            schedule(key, ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
    }

    /** A menu command may replace an acknowledged position, never an in-flight reader edit.
     * Commit only after HTTP success and compare again because a different activity can render
     * another page while the request is running. Do not hold the preferences lock across IO.
     */
    internal suspend fun mark(
        targets: Map<String, Position>,
        send: suspend () -> Unit,
    ): Boolean = markOutcome(targets, send = send) == MarkOutcome.Applied

    internal suspend fun markOutcome(
        targets: Map<String, Position>,
        stop: () -> Boolean = { false },
        existingOnly: Boolean = false,
        send: suspend () -> Unit,
    ): MarkOutcome = markLock.withLock {
        if (stop()) return@withLock MarkOutcome.Stopped
        val before = synchronized(lock) { targets.keys.associateWith(::read) }
        if (before.values.any { it.pending != null || it.conflict != null || it.sending != null }) {
            return@withLock MarkOutcome.Blocked
        }
        currentCoroutineContext().ensureActive()
        // A user can stop the batch during pagination or while another screen owns markLock.
        if (stop()) return@withLock MarkOutcome.Stopped
        send()
        synchronized(lock) {
            var unchanged = true
            var editor: SharedPreferences.Editor? = null
            for ((key, position) in targets) {
                // A whole-series command checks every current member, including migrated keys.
                // Avoid persisting a new row for every unopened book in a large library.
                if (existingOnly && !prefs.contains(key) && catalogueReads.none { key.startsWith(it.prefix) }) continue
                val current = read(key)
                // The directory may also finish *during* the write. A new catalogue hint
                // is not a page turn and does not supersede the accepted manual action.
                val hintOnly = current.catalogOnly && current.pending == null &&
                    current.conflict == null && current.sending == null
                if (current != before[key] && !hintOnly) {
                    unchanged = false
                    continue
                }
                val edit = editor ?: prefs.edit().also { editor = it }
                edit.putString(key, json.encodeToString(BookProgress(baseline = position, catalogOnly = true)))
                for (request in catalogueReads) {
                    if (key.startsWith(request.prefix)) request.superseded.add(key)
                }
            }
            editor?.apply()
            if (unchanged) MarkOutcome.Applied else MarkOutcome.AcceptedWithLocalChange
        }
    }

    /** Schedule sync immediately for any un-synced pending edit on this book (e.g., on reader pause/exit). */
    fun flushPending(key: String, afterIdle: Boolean = false) = synchronized(lock) {
        val entry = read(key)
        if (entry.pending != null && entry.conflict == null) {
            schedule(key, delayMs = if (afterIdle) 0L else PROGRESS_WORK_DELAY_MS)
        }
    }

    internal fun resolve(key: String, expected: BookProgress, useLocal: Boolean): Boolean = synchronized(lock) {
        val remote = expected.conflict ?: return@synchronized false
        if (read(key) != expected || expected.pending == null) return@synchronized false
        if (useLocal) {
            put(key, expected.copy(baseline = remote, conflict = null, sending = null))
            schedule(key)
        } else {
            put(key, BookProgress(baseline = remote))
        }
        true
    }

    internal fun beginSend(key: String, entry: BookProgress): Boolean = synchronized(lock) {
        val position = entry.pending ?: return@synchronized false
        if (read(key) != entry || entry.conflict != null) return@synchronized false
        put(key, entry.copy(sending = position))
        true
    }

    fun sent(key: String, position: Position) = synchronized(lock) {
        val after = read(key)
        if (after.sending != position) return@synchronized
        put(key, after.copy(baseline = position, sending = null, pending = after.pending?.takeUnless { it.matchesProgress(position) }))
        noteDelivery(key, after.baseline, position)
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

    private fun schedule(
        key: String,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
        delayMs: Long = PROGRESS_WORK_DELAY_MS,
    ) {
        val work = OneTimeWorkRequestBuilder<KomgaProgressWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 2, TimeUnit.MINUTES)
            .setInputData(workDataOf("book" to key)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(key, policy, work)
    }

    companion object {
        private const val SENDING_PREFIX = "sending/"
        private val lock = Any()
        private val catalogueReads = linkedSetOf<CatalogueRead>()
        private val markLock = Mutex()
        private val json = Json { ignoreUnknownKeys = true }
    }
}

internal const val MAX_PROGRESS_SYNC_ATTEMPTS = 4

/** Leave the actual position pending until a compatible edition or a new page selection. */
internal class KomgaProgressOutOfRange : Exception("Saved page outside the current Komga edition")

internal fun shouldDropKomgaProgressRetry(error: Throwable, runAttemptCount: Int): Boolean = when {
    error is KomgaProgressOutOfRange -> true
    error is KomgaAuthException -> true
    error is SSLException || error.cause is SSLException -> true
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
        return syncQueuedProgress(key, ProgressJournal(applicationContext), client, runAttemptCount) {
            WorkManager.getInstance(applicationContext).getWorkInfosForUniqueWorkFlow(key).first()
                .any { it.state == WorkInfo.State.BLOCKED }
        }
    }
}

internal suspend fun syncQueuedProgress(
    key: String,
    journal: ProgressJournal,
    client: KomgaApiClient,
    runAttemptCount: Int,
    hasSuccessor: suspend () -> Boolean = { false },
): WorkResult {
    var attempted: Position? = null
    return try {
        // A busy reader may invalidate both GET snapshots. Yield and coalesce the next burst.
        if (!syncKomgaProgress(key, journal, client, onAttempt = { attempted = it })) journal.flushPending(key)
        WorkResult.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        if (!shouldDropKomgaProgressRetry(failure, runAttemptCount)) return WorkResult.retry()
        // WorkManager propagates a terminal failure to an already appended successor.
        // Retire only the obsolete attempt. The journal, including a possibly delivered
        // PATCH, is untouched and the next worker must reconcile it with a fresh GET.
        val now = journal.read(key)
        if (attempted != null && now.syncStatus == KomgaProgressSyncStatus.Pending && now.pending != attempted) {
            return WorkResult.success()
        }
        // A newer page may already have been picked up by the last retry of
        // an older worker. Let the queued worker use its own retry budget.
        if (!shouldDropKomgaProgressRetry(failure, 0) && hasSuccessor()) WorkResult.success() else WorkResult.failure()
    }
}

// A manual retry bypasses WorkManager backoff, but must never race a worker's GET/PATCH.
// Fixed stripes keep memory bounded as the reader moves through a large library.
private val deliveryLocks = Array(32) { Mutex() }

internal suspend fun syncKomgaProgress(
    key: String,
    journal: ProgressJournal,
    client: KomgaApiClient,
    onAttempt: (Position) -> Unit = {},
    stillCurrent: () -> Boolean = { true },
): Boolean = deliveryLocks[key.hashCode().and(Int.MAX_VALUE) % deliveryLocks.size].withLock {
    val id = key.substringAfterLast('/')
    for (attempt in 1..2) {
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) return@withLock false
        val before = journal.read(key)
        if (before.pending == null || before.conflict != null) return@withLock true
        onAttempt(before.pending)
        val book = client.getBook(id, cancelThroughBody = true)
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) return@withLock false
        check(book.id == id && !book.deleted)
        val count = book.media.pagesCount
        val merged = journal.review(key, before, Position.from(book), count) ?: continue
        val page = merged.pending ?: return@withLock true
        if (merged.conflict != null) return@withLock true
        onAttempt(page)
        // Some servers implicitly complete a book on a PATCH of its last page, even when
        // completed=false. Never truncate a longer copy's progress onto that page.
        if (count > 0 && (page.page > count || page.page == count && !page.completed)) {
            throw KomgaProgressOutOfRange()
        }
        currentCoroutineContext().ensureActive()
        if (!journal.beginSend(key, merged)) continue
        client.updateReadProgress(id, page.page, page.completed)
        journal.sent(key, page)
    }
    journal.read(key).syncStatus != KomgaProgressSyncStatus.Pending
}
