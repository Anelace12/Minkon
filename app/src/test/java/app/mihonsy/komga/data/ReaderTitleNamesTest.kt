package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ReaderTitleNamesTest {
    private val empty = JsonObject(emptyMap())
    private val series = KomgaNameCache.series(empty, SeriesMetadataDto(title = "星海"), "file:///library/Printed%20Edition")
    private val online = BookDto(
        id = "book-id", name = "scan_008", url = "https://server/library/%E6%98%9F%20Vol.08.cbz?ignore=fixture",
        metadata = BookMetadataDto(title = "潮汐 / The Tide"), seriesTitle = "星海",
    )

    @Test
    fun readProgressAndMetadataAreNotFileVersions() {
        val book = Json.decodeFromString<BookDto>(
            """{"id":"7","name":"scan","fileHash":"abc","fileLastModified":"2026-01-01T00:00:00Z","sizeBytes":42,
                "readProgress":{"page":1,"lastModified":"later"}}""",
        )
        val saved = KomgaNameCache.book(empty, book)
        val file = KomgaNameCache.fileVersion(Json.decodeFromString<JsonObject>(saved.toString()))
        assertEquals(KomgaFileVersion("abc", "2026-01-01T00:00:00Z", 42), file)
        assertNull(KomgaFileVersion.from(book.copy(fileHash = " ", fileLastModified = null, sizeBytes = 0)))
        assertTrue(KomgaFileVersion("def").requiresRefresh(file))
        assertFalse(KomgaFileVersion("abc", "new time").requiresRefresh(file))
        assertFalse(KomgaFileVersion(bytes = 42).requiresRefresh(file))
        assertTrue(KomgaFileVersion(bytes = 43).requiresRefresh(file))
        assertTrue(KomgaFileVersion(modified = "new time", bytes = 42).requiresRefresh(file))
        assertTrue(KomgaFileVersion("abc").requiresRefresh(KomgaFileVersion(bytes = 42)))
    }

    @Test
    fun catalogAndArchiveNamesDoNotOverwriteEachOther() {
        val saved = KomgaNameCache.book(empty, online)
        assertEquals(KomgaNameCache.ReaderTitles("星海", "潮汐 / The Tide"),
            KomgaNameCache.readerTitles("old series", online.name, series, saved, true))
        assertEquals(KomgaNameCache.ReaderTitles("Printed Edition", "星 Vol.08.cbz"),
            KomgaNameCache.readerTitles("old series", online.name, series, saved, false))
        assertFalse(saved.toString().contains("server"))
        assertFalse(saved.toString().contains("fixture"))
    }

    @Test
    fun readerKeepsTheVolumeFromArchiveMetadataOnlineAndOffline() {
        val volume = BookDto("26", "[龍珠][鳥山明][bilibili]Vol.26.cbz",
            metadata = BookMetadataDto(title = "[龍珠][鳥山明][bilibili]Vol.26", number = "26"))
        val memo = KomgaNameCache.book(empty, volume)
        val seriesMemo = KomgaNameCache.series(empty, SeriesMetadataDto(title = "龙珠"), null)
        assertEquals("Vol.26", KomgaNameCache.readerTitles(null, volume.name, seriesMemo, memo, true).book)
        assertEquals("Vol.26", KomgaNameCache.readerTitles(null, volume.name, seriesMemo,
            KomgaNameCache.book(memo, BookDto("26", "offline"), catalogAvailable = false), true).book)
        assertEquals(volume.name, KomgaNameCache.readerTitles(null, volume.name, seriesMemo, memo, false).book)
    }

    @Test
    fun oldDatabaseUsesStoredLabelsWithoutGuessingAnExtensionOrAnId() {
        for (metadata in listOf(true, false)) {
            assertEquals(KomgaNameCache.ReaderTitles("Folder", "Vol.08"),
                KomgaNameCache.readerTitles("Folder", "Vol.08", empty, empty, metadata))
        }
        assertNull(KomgaNameCache.readerTitles(null, "komga://book/scope/book-id", empty, empty, false).book)
        assertEquals("book.cbz", KomgaNameCache.readerTitles(null, "C:/private/folder/book.cbz", empty, empty, false).book)
        val noPath = KomgaNameCache.book(empty, online.copy(url = null))
        assertEquals("潮汐 / The Tide", KomgaNameCache.readerTitles(null, null, null, noPath, false).book)
    }

    @Test
    fun missingMetadataUsesTheRealFilenameAndBookSeriesSummary() {
        val blank = online.copy(metadata = BookMetadataDto(title = "  "))
        val saved = KomgaNameCache.book(empty, blank)
        assertEquals(KomgaNameCache.ReaderTitles("星海", "星 Vol.08.cbz"),
            KomgaNameCache.readerTitles("Folder fallback", blank.name, empty, saved, true))
    }

    @Test
    fun persistedNamesRemainAvailableAfterAnOfflineReopenAndPartialRefresh() {
        val original = KomgaNameCache.book(empty, online)
        val persisted = Json.decodeFromString<JsonObject>(original.toString())
        val offlineSummary = BookDto(online.id, "offline-name")
        val saved = KomgaNameCache.book(persisted, offlineSummary, catalogAvailable = false)
        assertEquals(original, saved)
        assertEquals("潮汐 / The Tide", KomgaNameCache.readerTitles(null, offlineSummary.name, empty, saved, true).book)
        assertEquals("星 Vol.08.cbz", KomgaNameCache.readerTitles(null, offlineSummary.name, empty, saved, false).book)
        val fresh = KomgaNameCache.book(saved, online.copy(url = null, metadata = BookMetadataDto(title = "新标题")))
        assertEquals("新标题", KomgaNameCache.readerTitles(null, online.name, empty, fresh, true).book)
        assertEquals("星 Vol.08.cbz", KomgaNameCache.readerTitles(null, online.name, empty, fresh, false).book)
    }

    @Test
    fun filesystemSourcesUseLeafNamesAndKeepOpaqueProviderIdsPrivate() {
        assertEquals("page #12.cbz", KomgaNameCache.localReaderFile("/library/page #12.cbz", "page"))
        assertEquals("page #12.cbz", KomgaNameCache.localReaderFile("smb://profile/share/page #12.cbz", "page"))
        assertEquals("Vol + 1.pdf", KomgaNameCache.localReaderFile("webdav://profile/https://host/f/Vol%20+%201.pdf?id=fixture", "vol"))
        assertEquals("Vol + 1.pdf", KomgaNameCache.localReaderFile("115://profile/12/id/Vol%20%2B%201.pdf", "vol"))
        assertEquals("Selected book", KomgaNameCache.localReaderFile("content://provider/document/875", "Selected book"))
    }
}
