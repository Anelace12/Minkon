package eu.kanade.tachiyomi.ui.reader

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DisplayedChapterHistoryTest {
    private val history = DisplayedChapterHistory()

    @Test
    fun exitingBeforeNextImageCountsOnlyTheLastDisplayedChapter() {
        history.resume(100)
        assertNull(history.pause(200))
        assertNull(history.displayed(2, 300))
        assertNull(history.displayed(2, 400))
        val last = history.pause(800)!!
        assertEquals(2L, last.chapterId)
        assertEquals(500L, last.sessionReadDuration)
        assertNull(history.pause(900))
    }

    @Test
    fun switchingChaptersSnapshotsEachDurationAndExcludesBackgroundTime() {
        history.displayed(2, 100)
        val first = history.displayed(3, 600)!!
        val second = history.pause(700)!!
        history.resume(2000)
        assertNull(history.displayed(3, 2200))
        val resumed = history.displayed(2, 2500)!!
        assertEquals(listOf(2L, 3L, 3L), listOf(first, second, resumed).map { it.chapterId })
        assertEquals(listOf(500L, 100L, 500L), listOf(first, second, resumed).map { it.sessionReadDuration })
    }
}
