package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FileHistoryRangeTest {
    @Test
    fun cutoffIsStrictAndAllOnlyIncludesVisibleEntries() {
        val now = 90L * 86_400_000
        for ((option, days) in FileHistoryRange.entries.take(4).zip(listOf(1, 3, 7, 30))) {
            val cutoff = now - days * 86_400_000L
            assertFalse(option.includes(cutoff, now))
            assertTrue(option.includes(cutoff - 1, now))
            assertFalse(option.includes(now, now))
        }
        assertTrue(FileHistoryRange.ALL.includes(now, now))
        assertFalse(FileHistoryRange.ALL.includes(null, now))
        assertFalse(FileHistoryRange.ALL.includes(0, now))
    }
}
