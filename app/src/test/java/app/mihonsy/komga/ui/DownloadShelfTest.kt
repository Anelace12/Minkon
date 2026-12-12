package app.mihonsy.komga.ui

import app.mihonsy.komga.data.download.KomgaDownloadEntry
import eu.kanade.tachiyomi.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DownloadShelfTest {
    private val legacy = KomgaDownloadEntry(status = "completed")

    @Test
    fun oldFailureDoesNotFollowAReplacementMadeFromTheReader() {
        val original = legacy.copy(path = "old.cbz", completedAt = 1)
        val failed = ReplacementOutcome.Failed(original, R.string.dashboard_server_unavailable)
        assertEquals(R.string.dashboard_server_unavailable, failed.messageFor(original.copy()))
        val replacement = original.copy(path = "new.cbz", completedAt = 2)
        assertNull(failed.messageFor(replacement))
        assertNull(failed.messageFor(original.copy(completedAt = 2)))
        assertNull(downloadRowStatus(false, false, true, failed.messageFor(replacement)))
        assertEquals(R.string.download_changed, downloadRowStatus(false, true, false, failed.messageFor(replacement)))
    }

    @Test
    fun successOnlyAppearsOnceTheCommittedFileIsVisible() {
        val result = ReplacementOutcome.Completed("new.cbz")
        assertNull(result.messageFor(legacy.copy(path = "old.cbz")))
        assertEquals(R.string.download_complete, result.messageFor(legacy.copy(path = "new.cbz")))
        assertNull(result.messageFor(legacy.copy(path = "later.cbz")))
        assertNull(ReplacementOutcome.Completed("").messageFor(legacy))
    }

    @Test
    fun aSuccessfulReplacementCannotHideLaterDamageOrRemoval() {
        val success = R.string.download_complete
        assertEquals(success, downloadRowStatus(false, false, true, success))
        assertEquals(R.string.download_changed, downloadRowStatus(false, true, false, success))
        assertEquals(R.string.download_unavailable, downloadRowStatus(false, false, false, success))
        val failure = R.string.komga_invalid_download
        assertEquals(R.string.download_replace_failed, downloadRowStatus(false, true, false, failure))
        assertEquals(R.string.ui_download_busy, downloadRowStatus(true, true, false, failure))
        val changed = R.string.download_record_changed
        assertEquals(changed, downloadRowStatus(false, false, true, changed))
    }

    @Test
    fun oneBookDoesNotImplyACompleteSeries() {
        assertNull(knownSeriesTotal(listOf(legacy), null))
        assertNull(knownSeriesTotal(listOf(legacy), 0))
        assertEquals(32, knownSeriesTotal(listOf(legacy), 32))
    }

    @Test
    fun useLatestRecordedSeriesSizeAndHideContradictoryCounts() {
        val older = legacy.copy(totalBooks = 28, completedAt = 10)
        val newer = legacy.copy(totalBooks = 32, completedAt = 11)
        assertEquals(32, knownSeriesTotal(listOf(newer, older, legacy), 18))
        assertNull(knownSeriesTotal(listOf(legacy, legacy), 1))
        assertNull(knownSeriesTotal(listOf(older, newer.copy(totalBooks = 1)), 28))
    }
}
