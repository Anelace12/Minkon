package eu.kanade.tachiyomi.ui.reader.setting

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderScopeTest {
    @Test
    fun clearingBookDirectionKeepsItsOrientationAndRevealsSeriesDirection() {
        val series = ReadingMode.RIGHT_TO_LEFT.flagValue
        val rotation = ReaderOrientation.LANDSCAPE.flagValue
        val initial = replaceReaderFlag(rotation, ReadingMode.MASK, ReadingMode.WEBTOON.flagValue)
        assertEquals(ReadingMode.WEBTOON.flagValue, effectiveReaderFlag(initial, ReadingMode.MASK, series))
        val inherited = replaceReaderFlag(initial, ReadingMode.MASK, 0)
        assertEquals(rotation, inherited)
        assertEquals(series, effectiveReaderFlag(inherited, ReadingMode.MASK, series))
        assertEquals(rotation, effectiveReaderFlag(inherited, ReaderOrientation.MASK, 0))
    }
}
