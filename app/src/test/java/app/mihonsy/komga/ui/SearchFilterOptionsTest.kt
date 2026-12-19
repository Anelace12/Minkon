package app.mihonsy.komga.ui

import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class SearchFilterOptionsTest {
    @Test
    fun reopeningWhileLoadingOrAfterAnEmptyResponseDoesNotFetchAgain() = runTest {
        val options = SearchFilterOptions<String>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            options.load { requests++; release.await(); emptyList() }
        }
        assertTrue(options.loading)
        assertNull(options.items)
        options.load { requests++; listOf("unexpected") }
        release.complete(Unit)
        first.join()
        options.load { requests++; listOf("unexpected") }
        assertEquals(1, requests)
        assertFalse(options.loading)
        assertNull(options.failure)
        assertEquals(emptyList<String>(), options.items)
    }

    @Test
    fun retryReplacesAnErrorWithoutLeakingItToAnotherFilter() = runTest {
        val tags = SearchFilterOptions<String>()
        val other = SearchFilterOptions<String>()
        tags.load { throw IOException("private server details") }
        assertEquals(R.string.dashboard_server_unavailable, tags.failure)
        assertNull(tags.items)
        assertFalse(tags.loading)
        assertNull(other.failure)
        tags.load { listOf("ODD", "EVEN") }
        assertNull(tags.failure)
        assertEquals(listOf("ODD", "EVEN"), tags.items)
        assertNull(other.items)
    }

    @Test
    fun cancellationDuringSourceSwitchDoesNotPublishALateResponseOrAnError() = runTest {
        val options = SearchFilterOptions<String>()
        val release = CompletableDeferred<Unit>()
        val fetch = launch(start = CoroutineStart.UNDISPATCHED) {
            options.load {
                withContext(NonCancellable) { release.await() }
                listOf("previous account")
            }
        }
        fetch.cancel()
        release.complete(Unit)
        fetch.cancelAndJoin()
        assertNull(options.failure)
        assertNull(options.items)
        assertFalse(options.loading)
    }
}
