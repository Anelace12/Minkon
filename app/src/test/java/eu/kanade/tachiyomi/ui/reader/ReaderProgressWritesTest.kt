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
    fun theReaderOwnsTheEntireIdleDelayWithoutLosingPeriodicAndCompletionChecks() {
        assertEquals(0L, komgaSyncDelayMs(1, 0, 1, false))
        assertEquals(4_000L, komgaSyncDelayMs(3_001, 1, 1, false))
        assertEquals(4_000L, komgaSyncDelayMs(10_000, 1, 10, false))
        assertEquals(0L, komgaSyncDelayMs(10_001, 1, 10, false))
        assertEquals(0L, komgaSyncDelayMs(2, 1, 1, true))
        assertEquals(500L, komgaSyncDelayMs(119_501, 1, 1, false))
        assertEquals(0L, komgaSyncDelayMs(120_001, 1, 2, false))
    }

    @Test
    fun threeSecondTurnsPersistEveryPageButOnlyEnqueueTheLatestIdlePage() = runTest {
        val queue = ReaderProgressWrites(this, StandardTestDispatcher(testScheduler))
        val recorded = mutableListOf<Int>()
        val sent = mutableListOf<Int>()
        var timer: kotlinx.coroutines.Job? = null
        repeat(7) { index ->
            queue.submit {
                recorded += index
                timer?.cancel()
                timer = queue.after(komgaSyncDelayMs(1L + 3_000L * index, 1L, index + 1, false)) { sent += index }
            }
            advanceTimeBy(3_000L)
        }
        assertEquals((0..6).toList(), recorded)
        assertEquals(emptyList<Int>(), sent)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(6), sent)
    }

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
