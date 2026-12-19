package eu.kanade.tachiyomi.diagnostic

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DiagnosticWriteQueueTest {
    @Test
    fun exportOrdersBufferedNativeAndImmediateMessagesWithoutATrailingEmptyLine() {
        val disk = "3000|W|z|last\n1000|I|a|first\nbroken\n2000|D|b|same time\n"
        val native = "2000|D|c|native|payload\n"
        val lines = DiagnosticLogBuffer.formatSnapshot(disk, native).lines()
        assertEquals(listOf("first", "same time", "native|payload", "last"), lines.map { it.substringAfter(": ") })
        assertEquals("", DiagnosticLogBuffer.formatSnapshot("", null))
    }

    @Test
    fun overflowKeepsRecentLinesAndAnExplicitFlushCanStillTakeTheFirstLine() {
        val queue = DiagnosticWriteQueue(2)
        queue.offer("old")
        queue.offer("warning")
        queue.offer("crash")
        queue.awaitWork()
        assertEquals("warning", queue.poll())
        assertEquals("crash", queue.poll())
        assertTrue(queue.isEmpty())
        queue.offer("discard")
        queue.awaitWork()
        queue.clear()
        assertNull(queue.poll())
    }

    @Test
    fun offersBeforeAndDuringWaitsBothReachTheWriter() {
        val queue = DiagnosticWriteQueue(4)
        val writer = Executors.newSingleThreadExecutor()
        try {
            repeat(20) { index ->
                val ready = CountDownLatch(1)
                val result = writer.submit<String?> {
                    ready.countDown()
                    queue.awaitWork()
                    queue.poll()
                }
                assertTrue(ready.await(2, TimeUnit.SECONDS))
                queue.offer(index.toString())
                assertEquals(index.toString(), result.get(2, TimeUnit.SECONDS))
            }
        } finally {
            writer.shutdownNow()
        }
    }
}
