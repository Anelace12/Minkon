package eu.kanade.tachiyomi.ui.reader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderProgressWritesTest {
    @Test
    fun pageBurstsResetTheIdleDeadlineAndKeepOnlyTheNewestPage() = runTest {
        val queue = ReaderProgressWrites(this, StandardTestDispatcher(testScheduler))
        val flushed = mutableListOf<Int>()
        var timer: kotlinx.coroutines.Job? = null
        repeat(80) { index ->
            queue.submit {
                timer?.cancel()
                timer = queue.after(KOMGA_IDLE_SYNC_MS) { flushed += index }
            }
            advanceTimeBy(40)
        }
        assertEquals(emptyList<Int>(), flushed)
        advanceTimeBy(KOMGA_IDLE_SYNC_MS)
        assertEquals(listOf(79), flushed)
    }

    @Test
    fun immediateLifecycleFlushFollowsQueuedPageEdits() = runTest {
        val queue = ReaderProgressWrites(this, StandardTestDispatcher(testScheduler))
        val gate = CompletableDeferred<Unit>()
        var pending = 0
        var flushed = 0
        queue.submit { gate.await(); pending = 1 }
        queue.submit { pending = 2 }
        queue.submit { flushed = pending }
        runCurrent()
        assertEquals(0, flushed)
        gate.complete(Unit)
        runCurrent()
        assertEquals(2, flushed)
    }

    @Test
    fun idleDeadlineFlushesOnceWithoutAnotherSelection() = runTest {
        val queue = ReaderProgressWrites(this, StandardTestDispatcher(testScheduler))
        var count = 0
        queue.after(KOMGA_SYNC_TIME_INTERVAL_MS) { count++ }
        advanceTimeBy(119_999)
        assertEquals(0, count)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, count)
        advanceTimeBy(120_000)
        assertEquals(1, count)
    }
}
