package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class EntryTabSnapshotsTest {
    @Test
    fun homeRestoresOnlyVisibleSectionsForTheRequestedAccountAndLimit(@TempDir folder: File) = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<HomeQuery, HomeSectionContent>(this, 8)
        val saved = HomeShelfSnapshot(System.currentTimeMillis(), listOf(BookDto("b", "Book")), emptyList())
        disk.write("alice", "home-v1-ContinueReading-5", HomeShelfSnapshot.serializer(), saved)
        disk.write("alice", "home-v1-OnDeck-5", HomeShelfSnapshot.serializer(), saved)
        val query = HomeQuery("alice", HomeSection.ContinueReading, 5)
        val visible = listOf(HomeSection.ContinueReading, HomeSection.RecentlyReadBooks)
        restoreHomeSections(cache, disk, "alice", visible, 5, 0)
        assertEquals(saved.staleContent(), cache.current(query, 0))
        assertEquals(null, cache.current(query, 1))
        assertEquals(null, cache.peek(query.copy(section = HomeSection.OnDeck)))
        assertEquals(null, cache.peek(query.copy(section = HomeSection.RecentlyReadBooks)))
        assertEquals(null, cache.peek(query.copy(result = HomeResult.Display)))
        restoreHomeSections(cache, disk, "bob", visible, 5, 0)
        restoreHomeSections(cache, disk, "alice", visible, 10, 0)
        assertEquals(null, cache.peek(query.copy(connection = "bob")))
        assertEquals(null, cache.peek(query.copy(limit = 10)))

        val refreshed = HomeSectionContent(revision = 1, requestedAt = 100)
        cache.load(query, 1) { refreshed }
        restoreHomeSections(cache, disk, "alice", visible, 5, 0)
        assertEquals(refreshed, cache.current(query, 1))
    }

    @Test
    fun oldHomeKeepsItsBooksWhileVisibleRefreshRetries(@TempDir folder: File) = runTest {
        val disk = TabSnapshotDisk(folder)
        val cache = TabDataCache<HomeQuery, HomeSectionContent>(this, 8)
        val saved = HomeShelfSnapshot(42, listOf(BookDto("b", "Book")), emptyList())
        val query = HomeQuery("alice", HomeSection.ContinueReading, 5)
        disk.write("alice", "home-v1-ContinueReading-5", HomeShelfSnapshot.serializer(), saved)
        restoreHomeSections(cache, disk, "alice", listOf(query.section), 5, 0)
        assertEquals(saved.staleContent(), cache.peek(query))
        assertEquals(null, cache.current(query, 0))
        assertTrue(runCatching { cache.load(query, 0) { error("offline") } }.isFailure)
        assertEquals(saved.staleContent(), cache.peek(query))
        val updated = HomeSectionContent(revision = 0, requestedAt = System.currentTimeMillis())
        assertEquals(updated, cache.load(query, 0) { updated })
        assertEquals(updated, cache.load(query, 0) { error("duplicate request") })
    }

    @Test fun legacyRecentSnapshotRetainsBooksWithoutClaimingTimestampAccuracy() {
        val schema = RecentListSnapshot.serializer()
        val old = Json.decodeFromString(schema, """{"requestedAt":42,"books":[{"bookId":"b","title":"Book","page":8,"totalPages":23,"readAt":12}]}""")

        assertEquals(8, old.books.single().page)
        assertFalse(old.offsetAwareTimestamps)
        val fresh = old.copy(offsetAwareTimestamps = true)
        assertTrue(Json.decodeFromString(schema, Json.encodeToString(schema, fresh)).offsetAwareTimestamps)
    }

    @Test fun homePreviewStoresDisplayFieldsOnlyAndCannotMasqueradeAsFreshProgress() {
        val book = BookDto(
            "b", "/private-location/volume.cbz", url = "https://private-host/files/b?token=secret",
            seriesId = "s", seriesTitle = "Fate/stay night", media = MediaDto(pagesCount = 23),
            metadata = BookMetadataDto(title = "Book title", number = "2", summary = "unneeded-summary"),
            readProgress = ReadProgressDto(page = 9, readDate = "2026-01-02", deviceName = "private-device"),
        )
        val series = SeriesDto("s", "old", url = "https://private-host/private-location/Folder?token=secret",
            metadata = SeriesMetadataDto(title = "Series title", summary = "unneeded-summary"))
        val saved = HomeShelfSnapshot.from(HomeSectionContent(books = listOf(book, book.copy(id = "c")), series = listOf(series), requestedAt = 42), 1)
        val json = Json.encodeToString(HomeShelfSnapshot.serializer(), saved)
        listOf("private-location", "private-host", "token=", "unneeded-summary", "private-device").forEach {
            assertFalse(json.contains(it), it)
        }
        val restored = Json.decodeFromString(HomeShelfSnapshot.serializer(), json).staleContent()
        assertEquals(listOf("b"), restored.books.map { it.id })
        assertEquals("volume.cbz", restored.books.single().name)
        assertEquals("Fate/stay night", restored.books.single().seriesTitle)
        assertEquals(9, restored.books.single().readProgress?.page)
        assertEquals("Folder", restored.series.single().url)
        assertEquals(setOf("b"), restored.localIds)
        assertEquals(null, restored.revision)
    }
}
