package eu.kanade.tachiyomi.ui.reader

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
internal const val KOMGA_IDLE_SYNC_MS = 2_000L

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
