package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.LibraryDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CompletableDeferred
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class LibraryShelfSnapshotsTest {
    @TempDir lateinit var folder: File

    @Test
    fun oneRetryCoversBothFailuresButFilteredShelvesAreIndependentOfTheDirectory() {
        val query = LibraryShelfQuery("alice", "A", null, null, "name,asc", "name,asc", ReadFilter.All)
        assertEquals(LibraryShelfFailure(1, true), query.failure(directoryError = 1, seriesError = 2))
        assertEquals(LibraryShelfFailure(1, true), query.failure(directoryError = 1, seriesError = null))
        assertEquals(LibraryShelfFailure(2, false), query.failure(directoryError = null, seriesError = 2))
        val filtered = query.copy(libraryId = null, filterType = "tag", filterValue = "test")
        assertEquals(LibraryShelfFailure(2, false), filtered.failure(directoryError = 1, seriesError = 2))
        assertNull(filtered.failure(directoryError = 1, seriesError = null))
    }

    @Test
    fun repeatedOversizedRefreshCannotMakeAnOlderDiskCopyCurrent() = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<String, List<SeriesDto>>(this, 2)
        val client = mockk<KomgaApiClient>()
        val query = LibraryShelfQuery("alice", "A", null, null, "name,asc", "name,asc", ReadFilter.All)
        val old = listOf(SeriesDto("1", "Saved"))
        val huge = listOf(SeriesDto("2", "X".repeat(4 * 1024 * 1024)))
        coEvery { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") } returnsMany
            listOf(old, huge, huge, old).map { PageableDto(it, totalElements = 1, totalPages = 1) }
        assertEquals(old, query.load(cache, disk, client, 0))
        val large = query.load(cache, disk, client, 1)
        assertEquals("2", large.single().id)
        assertSame(large, query.load(cache, disk, client, 2))
        val cold = TabDataCache<String, List<SeriesDto>>(this, 2)
        assertEquals(old, query.restore(cold, disk, 0))
        assertNull(cold.current(query.key(), 0))
        assertEquals(old, query.load(cold, disk, client, 0))
        coVerify(exactly = 4) { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") }
    }

    @Test
    fun coldShelfRestoresOnlyCompletedPagesForTheSameQueryAndAccount() = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<String, List<SeriesDto>>(this, 2)
        val client = mockk<KomgaApiClient>()
        val query = LibraryShelfQuery("alice", "A", null, null, "name,asc", "name,asc", ReadFilter.All)
        val first = (1..200).map {
            SeriesDto(id = "$it", name = "Series $it", url = "file:///private/collection/Series%20$it")
        }
        var failSecond = true
        coEvery { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") } returns
            PageableDto(first, totalElements = 201, totalPages = 2)
        coEvery { client.getSeries(libraryId = "A", page = 1, size = 200, sort = "name,asc") } answers {
            if (failSecond) throw IOException("offline")
            PageableDto(listOf(SeriesDto("201", "Final")), totalElements = 201, totalPages = 2)
        }
        var preview: List<SeriesDto>? = null
        assertTrue(runCatching { query.load(cache, disk, client, 0) { preview = it } }.isFailure)
        assertEquals(first.map { it.id }, preview?.map { it.id })
        assertNull(query.restore(cache, disk))
        failSecond = false
        val fresh = query.load(cache, disk, client, 0)
        assertEquals(201, fresh.size)
        failSecond = true
        preview = null
        assertTrue(runCatching { query.load(cache, disk, client, 1) { preview = it } }.isFailure)
        assertNull(preview)
        assertEquals(fresh, cache.peek(query.key()))
        val cold = TabDataCache<String, List<SeriesDto>>(this, 2)
        assertEquals(fresh, query.restore(cold, disk))
        assertEquals("201", cold.peek(query.key())?.last()?.id)
        assertNull(query.copy(scope = "bob").restore(cold, disk))
        assertNull(query.copy(readFilter = ReadFilter.Unread).restore(cold, disk))
        assertTrue(folder.listFiles().orEmpty().none { "/private/collection" in it.readText() })
        coVerify(exactly = 3) { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") }
    }

    @Test
    fun leavingPausesPaginationAndReturningReusesTheFirstBatch() = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<String, List<SeriesDto>>(this, 2)
        val client = mockk<KomgaApiClient>()
        val query = LibraryShelfQuery("alice", "A", null, null, "name,asc", "name,asc", ReadFilter.All)
        val progress = cache.progress(query.key(), 0)
        val firstRequested = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val first = listOf(SeriesDto("1", "First"))
        coEvery { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") } coAnswers {
            firstRequested.complete(Unit)
            release.await()
            PageableDto(first, totalElements = 2, totalPages = 2)
        }
        coEvery { client.getSeries(libraryId = "A", page = 1, size = 200, sort = "name,asc") } returns
            PageableDto(listOf(SeriesDto("2", "Second")), totalElements = 2, totalPages = 2)
        val visit = async { query.load(cache, disk, client, 0, progress) }
        firstRequested.await()
        visit.cancelAndJoin()
        release.complete(Unit)
        assertEquals(first, progress.preview.first { it != null })
        coVerify(exactly = 0) { client.getSeries(libraryId = "A", page = 1, size = 200, sort = "name,asc") }
        assertNull(cache.peek(query.key()))
        assertSame(progress, cache.progress(query.key(), 0))
        assertEquals(2, query.load(cache, disk, client, 0, progress).size)
        coVerify(exactly = 1) { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") }
        assertNull(cache.progress(query.key(), 1).preview.value)
    }

    @Test
    fun warmShelfIsReadyBeforeFirstVisitAndOnlyRefreshesOnANewRevision() = runTest {
        val disk = TabSnapshotDisk(folder)
        val client = mockk<KomgaApiClient>()
        every { client.readerScope } returns "alice"
        val libraries = listOf(LibraryDto("A", "First"), LibraryDto("B", "Last visited"))
        val query = LibraryShelfQuery("alice", "B", null, null, "name,asc", "name,asc", ReadFilter.All)
        val series = listOf(SeriesDto("1", "Saved"))
        coEvery { client.getLibraries() } returns libraries
        coEvery { client.getSeries(libraryId = "B", page = 0, size = 200, sort = "name,asc") } returns
            PageableDto(series, totalElements = 1, totalPages = 1)
        loadLibraryDirectory(TabDataCache(this, 1), disk, client, 7)
        query.load(TabDataCache(this, 2), disk, client, 7)

        val directory = TabDataCache<String, List<LibraryDto>>(this, 1)
        val shelf = TabDataCache<String, List<SeriesDto>>(this, 2)
        suspend fun warm(scope: String) =
            restoreLibraryShelf(directory, shelf, disk, scope, "B", "name,asc", "name,asc", ReadFilter.All, 0)
        assertNull(warm("bob"))
        assertEquals(libraries, warm("alice"))
        assertEquals(libraries, directory.current("alice", 0))
        val snapshot = shelf.current(query.key(), 0)
        assertEquals(series, snapshot)
        assertNull(shelf.peek(query.copy(libraryId = "A").key()))
        assertNull(shelf.peek(query.copy(scope = "bob").key()))
        assertNull(shelf.peek(query.copy(readFilter = ReadFilter.Unread).key()))
        repeat(2) {
            assertEquals(libraries, loadLibraryDirectory(directory, disk, client, 0))
            assertSame(snapshot, query.load(shelf, disk, client, 0))
        }
        coVerify(exactly = 1) { client.getLibraries() }
        coVerify(exactly = 1) { client.getSeries(libraryId = "B", page = 0, size = 200, sort = "name,asc") }

        assertNull(shelf.current(query.key(), 1))
        loadLibraryDirectory(directory, disk, client, 1)
        assertSame(snapshot, query.load(shelf, disk, client, 1))
        coVerify(exactly = 2) { client.getLibraries() }
        coVerify(exactly = 2) { client.getSeries(libraryId = "B", page = 0, size = 200, sort = "name,asc") }

        folder.listFiles()!!.forEach { assertTrue(it.setLastModified(10_000L)) }
        val nextDirectory = TabDataCache<String, List<LibraryDto>>(this, 1)
        val nextShelf = TabDataCache<String, List<SeriesDto>>(this, 2)
        assertEquals(libraries, restoreLibraryDirectory(nextDirectory, disk, "alice", 0))
        val retained = query.restore(nextShelf, disk, 0)
        assertEquals(series, retained)
        assertNull(nextDirectory.current("alice", 0))
        assertNull(nextShelf.current(query.key(), 0))
        assertEquals(libraries, loadLibraryDirectory(nextDirectory, disk, client, 0))
        assertSame(retained, query.load(nextShelf, disk, client, 0))
        assertTrue(folder.listFiles()!!.all { isShelfSnapshotFresh(it.lastModified()) })
        coVerify(exactly = 3) { client.getLibraries() }
        coVerify(exactly = 3) { client.getSeries(libraryId = "B", page = 0, size = 200, sort = "name,asc") }
    }

    @Test
    fun selectionPrefersVisibleLibraryThenSavedThenFirstRemainingLibrary() {
        val directory = listOf(LibraryDto("A", "First"), LibraryDto("B", "Saved"))
        assertEquals("A", directory.selectedLibrary("A", "B"))
        assertEquals("B", directory.selectedLibrary("gone", "B"))
        assertEquals("A", directory.selectedLibrary(null, "gone"))
        assertNull(emptyList<LibraryDto>().selectedLibrary("A", "B"))
    }

    @Test
    fun emptyDirectoryIsReadyAndServerPathsNeverReachDisk() = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<String, List<LibraryDto>>(this, 2)
        val client = mockk<KomgaApiClient>()
        every { client.readerScope } returns "local"
        coEvery { client.getLibraries() } returns listOf(LibraryDto("A", "Library A", root = "/secret", url = "file:///secret"))
        assertEquals(listOf(LibraryDto("A", "Library A")), loadLibraryDirectory(cache, disk, client, 0))
        assertTrue(folder.listFiles().orEmpty().none { "/secret" in it.readText() })
        coEvery { client.getLibraries() } returns emptyList()
        assertEquals(emptyList<LibraryDto>(), loadLibraryDirectory(cache, disk, client, 1))
        val cold = TabDataCache<String, List<LibraryDto>>(this, 1)
        assertEquals(emptyList<LibraryDto>(), restoreLibraryDirectory(cold, disk, "local"))
        assertNull(restoreLibraryDirectory(cold, disk, "other"))
    }
}
