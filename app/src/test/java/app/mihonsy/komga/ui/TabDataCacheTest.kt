package app.mihonsy.komga.ui

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.IOException

class TabDataCacheTest {
    @Test
    fun returningTabJoinsTheLoadAfterItsOriginalWaiterLeft() = runTest {
        val cache = TabDataCache<String, List<String>>(this, 2)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        suspend fun fetch(): List<String> {
            requests++
            started.complete(Unit)
            release.await()
            return emptyList()
        }
        val firstVisit = async { cache.load("shelf", 0, ::fetch) }
        started.await()
        firstVisit.cancelAndJoin()
        val returnVisit = async(start = CoroutineStart.UNDISPATCHED) { cache.load("shelf", 0, ::fetch) }
        assertFalse(returnVisit.isCompleted)
        release.complete(Unit)
        assertEquals(emptyList<String>(), returnVisit.await())
        assertEquals(emptyList<String>(), cache.load("shelf", 0, ::fetch))
        assertEquals(1, requests)
    }

    @Test
    fun coldSnapshotSatisfiesFirstVisitButManualRefreshFetchesAgain() = runTest {
        val cache = TabDataCache<String, List<String>>(this, 2)
        cache.seed("home", listOf("saved"), revision = 0)
        var requests = 0
        suspend fun fetch() = listOf("live").also { requests++ }
        assertEquals(listOf("saved"), cache.load("home", 0, ::fetch))
        assertEquals(0, requests)
        assertEquals(listOf("live"), cache.load("home", 1, ::fetch))
        assertEquals(1, requests)
    }

    @Test
    fun failedRefreshRetainsSnapshotAndIsRetryable() = runTest {
        val cache = TabDataCache<String, String>(this, 2)
        cache.load("library", 1) { "old" }
        val error = runCatching { cache.load("library", 2) { throw IOException() } }
        assertTrue(error.exceptionOrNull() is IOException)
        assertEquals("old", cache.peek("library"))
        assertNull(cache.current("library", 2))
        assertEquals("new", cache.load("library", 2) { "new" })
    }

    @Test
    fun resumeOnlySkipsCompletedLoadsForTheCurrentRevision() = runTest {
        val cache = TabDataCache<String, String>(this, 2)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        cache.seed("library", "old", revision = 0)
        assertEquals("old", cache.current("library", 0))
        val loading = async {
            cache.load("library", 1) {
                started.complete(Unit)
                release.await()
                "new"
            }
        }
        started.await()
        assertEquals("old", cache.peek("library"))
        assertNull(cache.current("library", 0))
        assertNull(cache.current("library", 1))
        release.complete(Unit)
        assertEquals("new", loading.await())
        assertEquals("new", cache.current("library", 1))
        assertNull(cache.current("library", 0))
    }

    @Test
    fun lateOldRevisionCannotOverwriteNewData() = runTest {
        val cache = TabDataCache<String, String>(this, 1)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = async {
            cache.load("library", 0) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
                "obsolete"
            }
        }
        started.await()
        assertEquals("new", cache.load("library", 1) { "new" })
        release.complete(Unit)
        old.join()
        assertEquals("new", cache.peek("library"))
        cache.load("other", 1) { "another" }
        assertNull(cache.peek("library"))
    }
}
