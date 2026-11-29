package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeContinueTitleTest {
    private fun book(title: String, series: String = "Ink Road") = BookDto(
        id = "volume-2", name = "Ink Road Vol2.cbz", seriesTitle = series,
        metadata = BookMetadataDto(title = title, number = "2"),
    )

    @Test
    fun explicitSeriesLineRemovesOnlyAnUnambiguousVolumePrefix() {
        for (title in listOf("Vol2", "Ink Road Vol2", "Ink Road · Vol2", "Ink RoadVol2")) {
            assertEquals("Vol2", bookLabelInSeries(book(title), useMetadata = true), title)
        }
        assertEquals("Vol2: A New Day", bookLabelInSeries(book("Ink Road - Vol2: A New Day"), useMetadata = true))
        assertEquals("第2卷", bookLabelInSeries(book("龙珠第2卷", "龙珠"), useMetadata = true))
    }

    @Test
    fun subtitlesSimilarNamesAndUnnumberedTitlesRemainIntact() {
        for (title in listOf("Ink Road: A New Day", "Ink Road: Vol2", "Ink Roadwork Vol2", "Ink Road 2", "Ink Road New Day", "Ink Road")) {
            assertEquals(title, bookLabelInSeries(book(title), useMetadata = true), title)
        }
        assertEquals("龍珠 Vol2", bookLabelInSeries(book("龍珠 Vol2", "龙珠"), useMetadata = true))
        assertEquals("Vol2", bookLabelInSeries(book("Vol2", "Ink Road II"), useMetadata = true))
    }

    @Test
    fun homeUsesTheRecentLabelForArchiveTitlesAndSnapshots() {
        val volume = BookDto(
            "26", "[龍珠][鳥山明][bilibili]Vol.26.cbz", seriesTitle = "龙珠",
            metadata = BookMetadataDto(title = "[龍珠][鳥山明][bilibili]Vol.26", number = "26"),
        )
        assertEquals("龙珠 · Vol.26", KomgaTitles.seriesVolumeLabel("龙珠", volume, true))
        val saved = HomeShelfSnapshot.from(HomeSectionContent(books = listOf(volume)), 1).staleContent().books.single()
        assertEquals("龙珠 · Vol.26", KomgaTitles.seriesVolumeLabel("龙珠", saved, true))
    }

    @Test
    fun filenameModeKeepsTheRawFilename() {
        val raw = book("Ink Road Vol2").copy(name = "/shelf/Ink Road Vol2.cbz")
        assertEquals("Ink Road Vol2.cbz", bookLabelInSeries(raw, useMetadata = false))
        assertEquals("Vol2", bookLabelInSeries(raw, useMetadata = true))
        val archive = raw.copy(name = "imported basename", url = "file:/library/Ink%20Road%2002.cbz")
        assertEquals("Ink Road 02.cbz", bookLabelInSeries(archive, useMetadata = false))
    }

    @Test
    fun sharedFormatterCoversNumberedShelfAndExplicitSeriesContext() {
        val volume = book("Ink Road Vol2")
        assertEquals("Vol2", bookLabelInSeries("Ink Road Vol2", "Ink Road", true))
        assertEquals("Ink Road Vol2", bookLabelInSeries("Ink Road Vol2", "Ink Road", false))
        assertEquals("Vol2", volume.titledWithNumber(useMetadata = true))
        assertEquals("Vol2", volume.copy(seriesTitle = null).titledWithNumber("Ink Road", true))
        assertEquals("Ink Road Vol2", volume.copy(seriesTitle = null).titledWithNumber(useMetadata = true))
        assertEquals("2 · A New Day", book("A New Day").titledWithNumber(useMetadata = true))
        assertEquals("2 · Vol3", book("Ink Road Vol3").titledWithNumber(useMetadata = true))
        assertEquals("2 · Ink Road Vol2.cbz", volume.titledWithNumber(useMetadata = false))
    }
}
