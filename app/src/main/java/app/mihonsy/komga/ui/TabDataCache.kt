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

/** A bounded cache of successful screen queries. Loads belong to the host, so leaving a tab
 * cancels only its awaiter. A new revision supersedes an earlier request for the same key. */
internal class TabDataCache<K : Any, V : Any>(private val scope: CoroutineScope, private val capacity: Int) {
    init { require(capacity > 0) }

    private class Entry<V> {
        var value: V? = null
        var revision: Any? = null
        var pendingRevision: Any? = null
        var pending: Deferred<Result<V>>? = null
    }

    private val entries = LinkedHashMap<K, Entry<V>>(capacity, 0.75f, true)

    @Synchronized
    fun peek(key: K): V? = entries[key]?.value

    @Synchronized
    fun seed(key: K, value: V, revision: Any? = null) {
        val entry = entryFor(key)
        if (entry.value == null) {
            entry.value = value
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
            if (entry.pending == null && entry.revision == revision) {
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
