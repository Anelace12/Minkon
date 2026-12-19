package app.mihonsy.komga.ui

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileBrowserSearchTest {
    private val visited = mutableListOf<String>()
    private val batches = mutableListOf<List<String>>()
    private val locations = mutableListOf<String?>()

    private suspend fun scan(
        awaitVisible: suspend () -> Unit = {},
        contents: suspend (String) -> List<String>,
    ) = searchFileTree(
        root = "/",
        query = "book",
        awaitVisible = awaitVisible,
        list = { visited.add(it); contents(it) },
        name = { it.trimEnd('/').substringAfterLast('/').takeUnless { name -> name.endsWith(".txt") } },
        directory = { it.takeIf { path -> path.endsWith('/') } },
        identity = { it },
        publish = { folder, batch ->
            locations.add(folder.label)
            batches.add(batch)
        },
    )

    @Test
    fun closingSearchClearsItsScopeAndQueryButClearingTheTextKeepsFocusMode() {
        val search = FileBrowserSearch()
        search.active = true
        search.recursive = true
        search.query = "book"
        assertTrue(search.scanningTree)
        search.query = ""
        assertTrue(search.active)
        assertFalse(search.filtering)
        search.query = "other"
        search.close()
        assertFalse(search.active)
        assertFalse(search.recursive)
        assertEquals("", search.query)
    }

    @Test
    fun preservesNearerMatchesAndDistinctPathsWhileSkippingCyclesAndFailedFolders() = runTest {
        val outcome = scan {
            when (it) {
                "/" -> listOf("/a/", "/b/", "/a/", "/c/", "/book.txt", "/Book.cbz")
                "/a/" -> listOf("/a/nested/", "/a/book.cbz", "/a/book.cbz")
                "/b/" -> throw IOException()
                "/c/" -> listOf("/c/book.cbz", "/")
                else -> listOf("/a/nested/book.cbz")
            }
        }
        assertEquals(ScanOutcome.Incomplete, outcome)
        assertEquals(listOf(null, "a", "c", "a / nested"), locations)
        assertEquals(listOf("/", "/a/", "/b/", "/c/", "/a/nested/"), visited)
        assertEquals(listOf("/Book.cbz", "/a/book.cbz", "/c/book.cbz", "/a/nested/book.cbz"), batches.flatten())
    }

    @Test
    fun unreadableLocalFolderKeepsOtherMatchesButPreventsCompleteSelection() = runTest {
        val result = scan { folder ->
            localDirectoryEntries(true, { error("No fallback") }) {
                when (folder) {
                    "/" -> listOf("/empty/", "/missing/", "/ok/")
                    "/empty/" -> emptyList()
                    "/missing/" -> null
                    else -> listOf("/ok/book.cbz")
                }
            }
        }
        assertEquals(ScanOutcome.Incomplete, result)
        assertEquals(listOf("/ok/book.cbz"), batches.flatten())
        assertFalse(FileMatches<String, String>(false).apply { outcome = result }.complete)
    }

    @Test
    fun anInterruptionDoesNotBecomeAnEmptyFolderOrStartAnotherRequest() = runTest {
        val result = async {
            scan { if (it == "/") listOf("/a/", "/b/") else throw CancellationException() }
        }
        result.join()
        assertTrue(result.isCancelled)
        assertEquals(listOf("/", "/a/"), visited)
    }

    @Test
    fun pauseBetweenFoldersResumesInPlaceAndClosingWhilePausedStopsTheWalk() = runTest {
        val visible = CompletableDeferred<Unit>()
        val result = async {
            scan(awaitVisible = { if (visited.isNotEmpty()) visible.await() }) {
                if (it == "/") listOf("/a/") else listOf("/a/book.cbz")
            }
        }
        runCurrent()
        assertEquals(listOf("/"), visited)
        visible.complete(Unit)
        assertEquals(ScanOutcome.Complete, result.await())
        assertEquals(listOf("/", "/a/"), visited)
        val waiting = CompletableDeferred<Unit>()
        val cancelled = async { scan(awaitVisible = { waiting.await() }) { error("no request") } }
        runCurrent()
        cancelled.cancelAndJoin()
        assertEquals(listOf("/", "/a/"), visited)
    }

    @Test
    fun aLargeFolderPublishesInBatchesAndStopsBeforeTheNextDirectory() = runTest {
        val outcome = scan { listOf("/more/") + (1..700).map { "/book-$it" } }
        assertEquals(ScanOutcome.LimitReached, outcome)
        assertEquals(listOf("/"), visited)
        assertEquals(16, batches.size)
        assertEquals((1..500).map { "/book-$it" }, batches.flatten())
    }
}
