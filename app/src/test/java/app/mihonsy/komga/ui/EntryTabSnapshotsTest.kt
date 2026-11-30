package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EntryTabSnapshotsTest {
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
