package app.mihonsy.komga.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** A preview belongs to the same bounded entry as the shared fetch. Pausing only
 * blocks the next batch, so an already requested batch is never downloaded twice. */
internal class TabLoadProgress<V : Any>(val revision: Any) {
    val preview = MutableStateFlow<V?>(null)
    private val viewers = MutableStateFlow(0)

    suspend fun awaitViewer() { viewers.first { it > 0 } }

    suspend fun <T> watching(block: suspend () -> T): T {
        viewers.update { it + 1 }
        return try {
            block()
        } finally {
            viewers.update { it - 1 }
        }
    }
}

/** A bounded cache of successful screen queries. Loads belong to the host, so leaving a tab
 * cancels only its awaiter. A new revision supersedes an earlier request for the same key. */
internal class TabDataCache<K : Any, V : Any>(private val scope: CoroutineScope, private val capacity: Int) {
    init { require(capacity > 0) }

    private class Entry<V : Any> {
        var value: V? = null
        var progress: TabLoadProgress<V>? = null
        var revision: Any? = null
        var snapshotTime: Long? = null
        var pendingRevision: Any? = null
        var pending: Deferred<Result<V>>? = null

        fun matches(wanted: Any): Boolean =
            pending == null && revision == wanted && snapshotTime?.let { isShelfSnapshotFresh(it) } != false
    }

    private val entries = LinkedHashMap<K, Entry<V>>(capacity, 0.75f, true)

    @Synchronized
    fun peek(key: K): V? = entries[key]?.value

    @Synchronized
    fun current(key: K, revision: Any): V? =
        entries[key]?.takeIf { it.matches(revision) }?.value

    @Synchronized
    fun progress(key: K, revision: Any): TabLoadProgress<V> {
        val entry = entryFor(key)
        val current = entry.progress
        if (current != null && current.revision == revision) return current
        return TabLoadProgress<V>(revision).also {
            // Same filter/account only. Keep the previous preview visible during retry.
            if (entry.value == null) it.preview.value = current?.preview?.value
            entry.progress = it
        }
    }

    @Synchronized
    fun seed(key: K, value: V, revision: Any? = null, snapshotTime: Long? = null) {
        val entry = entryFor(key)
        if (entry.value == null) {
            entry.value = value
            entry.snapshotTime = snapshotTime
            if (entry.pending == null) entry.revision = revision
        }
    }

    private fun entryFor(key: K): Entry<V> {
        val entry = entries.getOrPut(key) { Entry() }
        if (entries.size > capacity) {
            val oldest = entries.entries.iterator()
            val evicted = oldest.next().value
            oldest.remove()
            evicted.pending?.cancel()
        }
        return entry
    }

    suspend fun load(key: K, revision: Any, fetch: suspend () -> V): V {
        val request = synchronized(this) {
            val entry = entryFor(key)
            if (entry.matches(revision)) {
                entry.value?.let { return it }
            }
            val pending = entry.pending
            if (pending != null && entry.pendingRevision == revision && !pending.isCancelled) {
                pending
            } else {
                pending?.cancel()
                entry.pendingRevision = revision
                scope.async(start = CoroutineStart.LAZY) {
                    val job = coroutineContext.job
                    try {
                        val value = fetch()
                        synchronized(this@TabDataCache) {
                            if (job.isActive && entry.pending === job) {
                                entry.value = value
                                entry.revision = revision
                                entry.snapshotTime = null
                            }
                        }
                        Result.success(value)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // A failed refresh keeps the previous snapshot available to the UI.
                        Result.failure(error)
                    } finally {
                        synchronized(this@TabDataCache) {
                            if (entry.pending === job) entry.pending = null
                        }
                    }
                }.also { entry.pending = it }
            }
        }
        return request.await().getOrThrow()
    }
}

@Composable
internal fun <K : Any, V : Any> rememberTabDataCache(owner: Any?, capacity: Int): TabDataCache<K, V> =
    key(owner, capacity) {
        val scope = rememberCoroutineScope()
        remember { TabDataCache(scope, capacity) }
    }
