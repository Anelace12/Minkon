package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.history.model.LocalHistoryItem

class KomgaRecentTitleTest {
    private val series = SeriesDto("s", "NAS folder", url = "file:///test/Raw%20folder", metadata = SeriesMetadataDto(title = "Ink Road"))
    private val book = BookDto("b", "scan_023.cbz", number = 23, seriesTitle = "Ink Road", media = MediaDto(pagesCount = 48),
        metadata = BookMetadataDto(title = "A New Day", number = "7.5"))
    private val otherMemo = JsonObject(mapOf("other" to JsonPrimitive(true)))
    private val oldRow = LocalHistoryItem(1, 2, 3, series.name, null, book.name, 23.0, 12, "komga://book/source/b", 0, null, 0)

    @Test
    fun catalogTitlesWinAndOriginalNamesRemainAvailable() {
        assertEquals("Ink Road · 7.5 · A New Day", KomgaTitles.recent(series, book, true))
        assertEquals("Raw folder · scan_023.cbz", KomgaTitles.recent(series, book, false))
        assertEquals("Ink Road · 7.5 · A New Day",
            KomgaTitles.recent(series, book.copy(metadata = book.metadata.copy(title = "Ink Road: A New Day")), true))
        val duplicate = book.copy(metadata = BookMetadataDto(title = "Ink Road · Volume 07", number = "7"))
        assertEquals("Ink Road · Volume 07", KomgaTitles.recent(series, duplicate, true))
        assertEquals("Ink Road · Vol.02", KomgaTitles.recent(series, book.copy(metadata = BookMetadataDto(title = "Vol.02", number = "2.0")), true))
        assertEquals("Ink Road · Vol.07.50", KomgaTitles.recent(series, book.copy(metadata = BookMetadataDto(title = "Vol.07.50", number = "7.500")), true))
        assertEquals("Ink Road · 2 · Vol.02.5", KomgaTitles.recent(series, book.copy(metadata = BookMetadataDto(title = "Vol.02.5", number = "2.0")), true))
        val cjk = book.copy(metadata = BookMetadataDto(title = "第07卷", number = "7"))
        assertEquals("Ink Road · 第07卷", KomgaTitles.recent(series, cjk, true))
        val cjkSeries = series.copy(metadata = SeriesMetadataDto(title = "星海"))
        assertEquals("星海第07卷", KomgaTitles.recent(cjkSeries, book.copy(metadata = BookMetadataDto(title = "星海第07卷", number = "7")), true))
        assertEquals("Ink Road · 7 · Room 7", KomgaTitles.recent(series, book.copy(metadata = BookMetadataDto(title = "Room 7", number = "7")), true))
        assertEquals("Ink Road · 23", KomgaTitles.recent(series, book.copy(metadata = BookMetadataDto()), true))
    }

    @Test
    fun scanFilenameWithTraditionalSeriesAndTrailingVolumeIsCleanOnlyInCatalogMode() {
        val dragonBall = SeriesDto(
            id = "dragon-ball", name = "db-folder", url = "file:///fixtures/db-folder",
            metadata = SeriesMetadataDto(title = "龙珠"),
        )
        val filename = "[龍珠][鳥山明][bilibili]Vol.26"
        val volume = BookDto(
            id = "db26", name = filename, url = "file:///fixtures/db-folder/$filename.cbz",
            seriesId = dragonBall.id, seriesTitle = "龙珠", number = 26,
            metadata = BookMetadataDto(title = filename, number = "26"),
        )
        val cached = oldRow.copy(
            mangaTitle = dragonBall.name,
            chapterName = volume.name,
            chapterUrl = "komga://book/fixture/db26",
            mangaMemo = KomgaNameCache.series(otherMemo, dragonBall.metadata, dragonBall.url),
            chapterMemo = KomgaNameCache.book(otherMemo, volume),
        )
        val offlineSeries = KomgaNameCache.localSeries(cached)
        val offlineBook = KomgaNameCache.localBook(cached)
        assertEquals("龙珠 · Vol.26", KomgaTitles.recent(dragonBall, volume, true))
        assertEquals("龙珠 · Vol.26", KomgaTitles.recent(offlineSeries, offlineBook, true))
        assertEquals("db-folder · $filename.cbz", KomgaTitles.recent(dragonBall, volume, false))
        assertEquals("db-folder · $filename.cbz", KomgaTitles.recent(offlineSeries, offlineBook, false))

        val edited = volume.copy(metadata = volume.metadata.copy(title = "战士的决心"))
        assertEquals("龙珠 · 26 · 战士的决心", KomgaTitles.recent(dragonBall, edited, true))
        val updatedCache = cached.copy(chapterMemo = KomgaNameCache.book(cached.chapterMemo, edited))
        assertEquals("龙珠 · 26 · 战士的决心", KomgaTitles.recent(offlineSeries, KomgaNameCache.localBook(updatedCache), true))
    }

    @Test
    fun volumeInsideBracketsSurvivesRemovingFilenameTagsWithoutAddingANumberTwice() {
        val valley = SeriesDto("valley", "风之谷", metadata = SeriesMetadataDto(title = "风之谷"))
        val filename = "[風之谷][宮崎駿][第01卷][掃圖]"
        val first = BookDto(
            id = "v1", name = filename, seriesId = valley.id, seriesTitle = "风之谷",
            metadata = BookMetadataDto(title = filename, number = "1.0"),
        )
        assertEquals("风之谷 · 第01卷", KomgaTitles.recent(valley, first, true))
    }

    @Test
    fun offlineRowsMatchOnlineAndAuthoritativeEditsReplaceOldTitles() {
        assertFalse(KomgaNameCache.hasCatalog(oldRow))
        val seriesMemo = KomgaNameCache.series(otherMemo, series.metadata, series.url)
        val bookMemo = KomgaNameCache.book(otherMemo, book)
        val cached = oldRow.copy(mangaMemo = seriesMemo, chapterMemo = bookMemo)
        val local = KomgaNameCache.localBook(cached)
        assertTrue(KomgaNameCache.hasCatalog(cached))
        assertEquals(otherMemo["other"], cached.chapterMemo["other"])
        assertEquals(book.id, local.id)
        assertEquals(48, local.media.pagesCount)
        for (useMetadata in listOf(true, false)) {
            assertEquals(KomgaTitles.recent(series, book, useMetadata), KomgaTitles.recent(KomgaNameCache.localSeries(cached), local, useMetadata))
        }
        val partial = BookDto("b", book.name)
        assertEquals(bookMemo, KomgaNameCache.book(bookMemo, partial, catalogAvailable = false))
        assertEquals(seriesMemo, KomgaNameCache.series(seriesMemo, null, null))
        val removed = cached.copy(chapterMemo = KomgaNameCache.book(bookMemo, partial))
        assertEquals(null, KomgaNameCache.localBook(removed).metadata.title)
        assertEquals(book.name, KomgaTitles.book(KomgaNameCache.localBook(removed)))
        val renamed = book.copy(metadata = book.metadata.copy(title = "Spring Tide"))
        val updated = cached.copy(chapterMemo = KomgaNameCache.book(bookMemo, renamed))
        assertEquals("Ink Road · 7.5 · Spring Tide", KomgaTitles.recent(KomgaNameCache.localSeries(updated), KomgaNameCache.localBook(updated), true))
    }
}
