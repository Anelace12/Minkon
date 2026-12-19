package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.PROGRESS_WORK_DELAY_MS
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val KOMGA_SYNC_TIME_INTERVAL_MS = 120_000L
// Keep the same four-second idle target. Delay the enqueue itself while the
// reader is open so another turn can still cancel it without starting a worker.
internal const val KOMGA_IDLE_SYNC_MS = 2_000L + PROGRESS_WORK_DELAY_MS

internal fun komgaSyncDelayMs(now: Long, last: Long, count: Int, completed: Boolean): Long {
    val elapsed = now - last
    if (last == 0L || completed || count >= 10 && elapsed >= 10_000L) return 0L
    return (KOMGA_SYNC_TIME_INTERVAL_MS - elapsed).coerceIn(0L, KOMGA_IDLE_SYNC_MS)
}

internal class ReaderProgressWrites(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Mutex()

    // Enter the queue on the caller so an immediate pause cannot pass a rendered-page write.
    fun submit(write: suspend () -> Unit) = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) {
            lock.withLock { withContext(io) { write() } }
        }
    }

    fun after(delayMs: Long, flush: () -> Unit) = scope.launch(io) {
        delay(delayMs)
        lock.withLock { flush() }
    }
}
