package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.sync.MarkOutcome
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class BatchProgressTest {
    private val ids = linkedSetOf("a", "b", "c")

    @Test
    fun stoppingDuringLookupCancelsOnlyTheReadAndKeepsEveryUnsentItem() = runTest {
        val control = BatchControl()
        val reading = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val result = async {
            markBatch(ids, control) {
                control.lookup<String> {
                    reading.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                } ?: return@markBatch MarkOutcome.Stopped
                error("No write should start")
            }
        }
        reading.await()
        control.stop()
        val stopped = result.await()
        assertTrue(cancelled.isCompleted)
        assertEquals(ids, stopped.remaining)
        assertNull(stopped.failure)
        assertNull(control.lookup<String> { error("No more lookups") })
    }

    @Test
    fun interruptedSeriesLookupAndStopsBeforeSendKeepEveryUnsentItemSelected() = runTest {
        val timeout = java.net.SocketTimeoutException("lookup")
        val failure = markBatch(ids, { false }) { throw BatchLookupFailure(timeout) }
        assertSame(timeout, failure.failure)
        assertEquals(ids, failure.remaining)
        assertNull(failure.unconfirmedId)
        val stopped = markBatch(ids, { false }) {
            if (it == "a") MarkOutcome.Applied else MarkOutcome.Stopped
        }
        assertEquals(setOf("b", "c"), stopped.remaining)
        assertEquals(1, stopped.confirmed)
        assertFalse(stopped.blocked)
        assertNull(stopped.failure)
    }

    @Test
    fun retryCannotEraseNewRemoteProgressOfAnAlreadyAcceptedVolume() = runTest {
        val pages = ids.associateWith { 13 }.toMutableMap()
        val requests = mutableListOf<String>()
        val offline = KomgaException("Unavailable", 503)
        val result = markBatch(ids, { false }) { id ->
            requests.add(id)
            if (id == "b") throw offline
            pages[id] = 0
            MarkOutcome.Applied
        }
        assertSame(offline, result.failure)
        assertEquals(1, result.confirmed)
        assertNull(result.unconfirmedId)
        assertEquals(setOf("b", "c"), result.remaining)
        pages["a"] = 6
        val retry = markBatch(result.remaining, { false }) { id ->
            requests.add(id)
            pages[id] = 0
            MarkOutcome.Applied
        }
        assertTrue(retry.remaining.isEmpty())
        assertNull(retry.failure)
        assertEquals(listOf("a", "b", "b", "c"), requests)
        assertEquals(mapOf("a" to 6, "b" to 0, "c" to 0), pages)
    }

    @Test
    fun lostDeleteReplyDoesNotReplayAnEditOverNewReadingOnAnotherDevice() = runTest {
        val client = mockk<KomgaApiClient>()
        val pages = ids.associateWith { 13 }.toMutableMap()
        coEvery { client.deleteReadProgress(any()) } answers {
            val id = firstArg<String>()
            pages[id] = 0
            if (id == "b") throw IOException("Reply lost after commit")
        }
        suspend fun markUnread(selection: Set<String>) = markBatch(selection, { false }) { id ->
            client.deleteReadProgress(id)
            MarkOutcome.Applied
        }
        val first = markUnread(ids)
        assertEquals(1, first.confirmed)
        assertEquals("b", first.unconfirmedId)
        assertEquals(setOf("c"), first.remaining)
        assertEquals(mapOf("a" to 0, "b" to 0, "c" to 13), pages)
        pages["b"] = 6
        val retry = markUnread(first.remaining)
        assertEquals(1, retry.confirmed)
        assertNull(retry.failure)
        assertEquals(mapOf("a" to 0, "b" to 6, "c" to 0), pages)
        coVerify(exactly = 1) { client.deleteReadProgress("b") }
    }

    @Test
    fun missingFinalSeriesReplyLeavesNoSelectionButCannotBeCountedAsSuccess() = runTest {
        val result = markBatch(ids, { false }) { id ->
            if (id == "c") throw java.net.SocketTimeoutException("Read timed out")
            MarkOutcome.Applied
        }
        assertTrue(result.remaining.isEmpty())
        assertEquals(2, result.confirmed)
        assertEquals("c", result.unconfirmedId)
    }

    @Test
    fun onlyBlockedSeriesRemainsSelectedAfterAConcurrentTurnAndAnIndependentSuccess() = runTest {
        val result = markBatch(ids, { false }) { id ->
            when (id) {
                "a" -> MarkOutcome.Blocked
                "b" -> MarkOutcome.AcceptedWithLocalChange
                else -> MarkOutcome.Applied
            }
        }
        assertTrue(result.blocked)
        assertTrue(result.changed)
        assertEquals(2, result.confirmed)
        assertEquals(setOf("a"), result.remaining)
    }

    @Test
    fun userStopFinishesInFlightRequestAndRetainsUntouchedVolumes() = runTest {
        var stop = false
        val result = markBatch(ids, { stop }) { id ->
            assertEquals("a", id)
            stop = true
            MarkOutcome.Applied
        }
        assertFalse(result.changed)
        assertFalse(result.blocked)
        assertNull(result.failure)
        assertEquals(setOf("b", "c"), result.remaining)
    }

    @Test
    fun cancellationIsNeverReportedAsAPartialFailureOrFollowedByAnotherRequest() = runTest {
        val cancelled = CancellationException("source changed")
        val calls = mutableListOf<String>()
        val result = runCatching {
            markBatch(ids, { false }) {
                calls.add(it)
                throw cancelled
            }
        }
        assertSame(cancelled, result.exceptionOrNull())
        assertEquals(listOf("a"), calls)
    }

    @Test
    fun connectionFailuresAndLostUpstreamRepliesHaveDifferentRetryRules() = runTest {
        for (error in listOf(java.net.UnknownHostException(), java.net.ConnectException(), KomgaException("Busy", 503))) {
            val result = markBatch(ids, { false }) { throw error }
            assertEquals(ids, result.remaining)
            assertNull(result.unconfirmedId)
        }
        for (status in listOf(408, 500, 502, 504)) {
            val result = markBatch(ids, { false }) { throw KomgaException("Unknown result", status) }
            assertEquals(setOf("b", "c"), result.remaining)
            assertEquals("a", result.unconfirmedId)
            assertEquals(0, result.confirmed)
        }
    }

    @Test
    fun filterBelongsToItsOriginalAccountEvenIfTheSameTagExistsElsewhere() {
        val filter = ShelfFilter("original", "tag", "same label")
        assertSame(filter, filter.forSource("original"))
        assertNull(filter.forSource("different"))
        assertNull(filter.forSource(null))
    }

    @Test
    fun restoredShelfRequiresOriginalAccountEvenAtTheSameServer() {
        val a = KomgaConnection(id = "first", baseUrl = "https://example.invalid", apiKey = "a")
        val b = a.copy(id = "second", apiKey = "b")
        assertSame(a, shelfAccount(a.readerScope(), listOf(b, a)))
        assertNull(shelfAccount(a.readerScope(), listOf(b)))
        assertNull(shelfAccount(a.readerScope(), listOf(a.copy(apiKey = "new"))))
        assertNull(shelfAccount(null, listOf(a, b)))
        assertSame(a, shelfAccount(null, listOf(a)))
    }
}
