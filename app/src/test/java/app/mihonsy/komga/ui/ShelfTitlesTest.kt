package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ShelfTitlesTest {
    @Test
    fun separateVolumeLineStartsWithTheDiscriminatingNumber() {
        val series = "北港列车与消失的第七站 · 第一部"
        val volume = BookDto(
            "1-12", "raw_12.cbz", seriesTitle = series,
            metadata = BookMetadataDto(number = "12", title = "第12卷 · 回到灯塔的路"),
        )
        val caption = bookCaption(volume, true)
        assertEquals(series, caption.first)
        assertTrue(caption.second.startsWith("第12卷"), caption.second)
        assertEquals("raw_12.cbz", bookCaption(volume, false).second)
        assertEquals("12 · 回到灯塔的路", bookCaption(volume.copy(metadata = volume.metadata.copy(title = "回到灯塔的路")), true).second)
        assertEquals("第12卷 · 回到灯塔的路", bookCaption(volume.copy(metadata = volume.metadata.copy(title = "回到灯塔的路 · 第12卷")), true).second)
    }

    @Test
    fun narrowRecentKeepsEditionAndVolumeWhileLeavingOtherNamesAlone() {
        val series = "北港列车与消失的第七站 · 第一部"
        assertEquals(series to "第09卷 · 回到灯塔的路", splitRecentTitle("$series · 第09卷 · 回到灯塔的路"))
        assertEquals("Lighthouse" to "12 · Lights", splitRecentTitle("Lighthouse · 12 · Lights"))
        assertEquals(null, splitRecentTitle("A · B · Field notes.cbz"))
        assertEquals(null, splitRecentTitle("第12卷 · 回到灯塔的路"))
    }

    @Test
    fun shortEditionNamesStayIntactWithoutSplittingLongTitlesOrUnmarkedNames() {
        for (edition in listOf("第一部", "第二部", "番外集", "第029辑", "Vol. 7")) {
            val name = "北港列车与消失的第七站 · $edition"
            assertEquals(edition, name.drop(shelfEditionStart(name)))
        }
        assertEquals(-1, shelfEditionStart("A-SERIES-201"))
        assertEquals(-1, shelfEditionStart("North · The Lighthouse"))
    }
}

class HomeFailureTest {
    @Test
    fun mergeOnlyRepeatedTemporaryFailuresForThisHome() {
        val offline = eu.kanade.tachiyomi.R.string.dashboard_server_unavailable
        val expired = eu.kanade.tachiyomi.R.string.dashboard_connection_invalid
        assertEquals(false, combineHomeRetries(listOf(offline, expired)))
        assertEquals(false, combineHomeRetries(listOf(expired, expired)))
        assertEquals(true, combineHomeRetries(listOf(offline, expired, offline)))
    }
}
