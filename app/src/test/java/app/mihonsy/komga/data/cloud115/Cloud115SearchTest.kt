package app.mihonsy.komga.data.cloud115

import app.mihonsy.komga.data.cloud115.Cloud115Api.PageResult
import app.mihonsy.komga.data.cloud115.Cloud115Page.Status
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class Cloud115SearchTest {
    private fun page(start: Int, count: Int) = List(count) {
        val id = (start + it).toString()
        Cloud115Entry("Book$id", false, id, "0", id)
    }

    @Test fun searchAndLayoutsShareKeysForMissingIdsAndMixedKinds() = runTest {
        val folder = Cloud115Entry("Book", true, "", "123", "")
        val other = folder.copy(parentCid = "456")
        val identified = folder.copy(fid = "789")
        val archive = Cloud115Entry("Book.cbz", false, "789", "123", "pc")
        val withoutId = archive.copy(fid = "", pickCode = "other")
        val rows = listOf(folder, other, identified, archive, withoutId)
        val results = Cloud115Api.collectPages(200, 10000, 200, {}) { offset, _ ->
            PageResult(rows + rows, 10, offset)
        }.entries
        assertEquals(rows, results)
        assertEquals(rows.size, results.map { it.browseKey }.toSet().size)
        assertTrue(folder.missingTarget)
        assertTrue(archive.copy(pickCode = " ").missingTarget)
        assertFalse(identified.missingTarget)
        assertFalse(archive.missingTarget)
        assertFalse(withoutId.missingTarget)
        assertFalse(archive.copy(name = "notes.txt", pickCode = "").missingTarget)
    }

    @Test fun missingCountStillChecksTheNextPageAndRejectsRepeatingPages() = runTest {
        val calls = mutableListOf<Int>()
        val result = Cloud115Api.collectPages(200, 10000, 200, {}) { offset, _ ->
            calls.add(offset)
            PageResult(page(0, 200), 0, offset)
        }
        assertEquals(listOf(0, 200), calls)
        assertEquals(200, result.entries.size)
        assertEquals(Status.Incomplete, result.status)
    }

    @Test fun nextPageWaitsForForegroundAndDeduplicatesTheOverlap() = runTest {
        val paused = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val result = async {
            Cloud115Api.collectPages(200, 10000, 200, {
                if (calls.isNotEmpty()) {
                    paused.complete(Unit)
                    resume.await()
                }
            }) { offset, _ ->
                calls.add(offset)
                PageResult(if (offset == 0) page(0, 200) else page(199, 2), 202, offset)
            }
        }
        paused.await()
        assertEquals(listOf(0), calls)
        resume.complete(Unit)
        assertEquals(page(0, 201), result.await().entries)
        assertEquals(Status.Incomplete, result.await().status)
        assertEquals(listOf(0, 200), calls)
    }

    @Test fun leavingTheSourceCancelsTheNextRequest() = runTest {
        val first = CompletableDeferred<Unit>()
        var calls = 0
        val result = async {
            Cloud115Api.collectPages(200, 10000, 200, {}) { offset, _ ->
                calls++
                first.complete(Unit)
                PageResult(page(0, 200), 1000, offset)
            }
        }
        first.await()
        result.cancelAndJoin()
        assertEquals(1, calls)
    }

    @Test fun firstPageFailurePropagatesButLaterFailureKeepsRows() = runTest {
        val failure = IOException()
        val first = runCatching { Cloud115Api.collectPages(2, 10, 0, {}) { _, _ -> throw failure } }
        assertEquals(failure, first.exceptionOrNull())
        val later = Cloud115Api.collectPages(2, 10, 0, {}) { offset, _ ->
            if (offset > 0) throw failure
            PageResult(page(0, 2), 4, 0)
        }
        assertEquals(page(0, 2), later.entries)
        assertEquals(Status.Incomplete, later.status)
    }

    @Test fun cancellationOnLaterPageIsNeverPartialSuccess() = runTest {
        val failure = CancellationException()
        val result = runCatching {
            Cloud115Api.collectPages(2, 10, 0, {}) { offset, _ ->
                if (offset > 0) throw failure
                PageResult(page(0, 2), 4, 0)
            }
        }
        assertEquals(failure, result.exceptionOrNull())
    }

    @Test fun missingTotalDoesNotStopAfterAFullDirectoryPage() = runTest {
        val calls = mutableListOf<Int>()
        val result = Cloud115Api.collectPages(1, 10, 0, {}) { offset, _ ->
            calls += offset
            val raw = if (offset == 0) """{"data":[[{"fid":1,"fn":"Book"}]]}""" else """{"data":[]}"""
            Cloud115Api.parsePage(Json.parseToJsonElement(raw).jsonObject, offset)
        }
        assertEquals(listOf(0, 1), calls)
        assertEquals("Book", result.entries.single().name)
        assertEquals(Status.Complete, result.status)
    }

    @Test fun unexpectedOffsetDiscardsTheWrongPageAndOffersRetryEvenOnTheFirstPage() = runTest {
        for (badOffset in listOf(0, 2)) {
            val result = Cloud115Api.collectPages(2, 10, 0, {}) { offset, limit ->
                PageResult(page(offset, limit), 4, if (offset == badOffset) 1 else offset)
            }
            assertEquals(page(0, badOffset), result.entries)
            assertEquals(Status.Incomplete, result.status)
        }
    }

    @Test fun shortOrEmptyPagesAreOnlyCompleteIfConsistentWithTheCount() = runTest {
        for (count in 0..1) {
            val result = Cloud115Api.collectPages(2, 10, 0, {}) { offset, _ ->
                PageResult(page(0, count), 3, offset)
            }
            assertEquals(page(0, count), result.entries)
            assertEquals(Status.Incomplete, result.status)
        }
    }

    @Test fun limitsAreEnforcedAtRequestTimeAndExactKnownTotalsAreComplete() = runTest {
        for (total in listOf(0, 3, 4)) {
            val calls = mutableListOf<Pair<Int, Int>>()
            val result = Cloud115Api.collectPages(2, 3, 0, {}) { offset, limit ->
                calls.add(offset to limit)
                PageResult(page(offset, limit), total, offset)
            }
            assertEquals(listOf(0 to 2, 2 to 1), calls)
            assertEquals(page(0, 3), result.entries)
            assertEquals(if (total == 3) Status.Complete else Status.LimitReached, result.status)
        }
    }
}
