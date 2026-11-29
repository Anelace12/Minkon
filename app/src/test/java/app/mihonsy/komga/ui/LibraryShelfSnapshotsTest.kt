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
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class LibraryShelfSnapshotsTest {
    @TempDir lateinit var folder: File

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
        assertTrue(runCatching { query.load(cache, disk, client, 0) }.isFailure)
        assertNull(query.restore(cache, disk))
        failSecond = false
        val fresh = query.load(cache, disk, client, 0)
        assertEquals(201, fresh.size)
        val cold = TabDataCache<String, List<SeriesDto>>(this, 2)
        assertEquals(fresh, query.restore(cold, disk))
        assertEquals("201", cold.peek(query.key())?.last()?.id)
        assertNull(query.copy(scope = "bob").restore(cold, disk))
        assertNull(query.copy(readFilter = ReadFilter.Unread).restore(cold, disk))
        assertTrue(folder.listFiles().orEmpty().none { "/private/collection" in it.readText() })
        coVerify(exactly = 2) { client.getSeries(libraryId = "A", page = 0, size = 200, sort = "name,asc") }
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
