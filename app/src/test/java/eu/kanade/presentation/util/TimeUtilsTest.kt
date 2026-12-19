package eu.kanade.presentation.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class TimeUtilsTest {
    private val now = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()

    private fun relative(minutes: Long) = timeSpan(now + minutes * 60_000, now, ZoneOffset.UTC)

    @Test
    fun roundsTowardThePresentAndPreservesFutureDates() {
        assertEquals(TimeSpan.Minutes(0), timeSpan(now - 59_999, now, ZoneOffset.UTC))
        assertEquals(TimeSpan.Minutes(-1), relative(-1))
        assertEquals(TimeSpan.Minutes(59), relative(59))
        assertEquals(TimeSpan.Hours(-1), relative(-60))
        assertEquals(TimeSpan.Hours(23), relative(24 * 60 - 1))
        assertEquals(TimeSpan.Days(1), relative(24 * 60))
        assertEquals(TimeSpan.Days(-6), relative(-6 * 24 * 60))
    }

    @Test
    fun datesAtLeastAWeekAwayIncludeTheYearOnlyIfDifferent() {
        assertEquals(TimeSpan.CalendarDate(false), relative(-7 * 24 * 60))
        assertEquals(TimeSpan.CalendarDate(true), relative(13 * 24 * 60))
        assertEquals(TimeSpan.CalendarDate(true), relative(-365 * 24 * 60))
    }

    @Test
    fun countsLocalDaysWhenClocksMoveForward() {
        val zone = ZoneId.of("America/New_York")
        val before = Instant.parse("2026-03-07T17:00:00Z").toEpochMilli()
        val after = Instant.parse("2026-03-09T16:00:00Z").toEpochMilli()
        assertEquals(TimeSpan.Days(-2), timeSpan(before, after, zone))
        assertEquals(TimeSpan.Days(2), timeSpan(after, before, zone))
    }
}
