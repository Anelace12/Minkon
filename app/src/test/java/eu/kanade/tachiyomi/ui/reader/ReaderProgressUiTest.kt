package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.KomgaProgressSyncStatus
import eu.kanade.presentation.reader.ReaderPageDisplay
import eu.kanade.presentation.reader.components.previewPageLabel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReaderProgressUiTest {
    @Test
    fun spreadUsesReadingOrderAndTheLastVisiblePageSetsThePercent() {
        val pages = ReaderPageDisplay(5, 6, 24)
        assertEquals("5-6", pages.label)
        assertEquals("5-6 / 24", pages.counter)
        assertEquals("25%", pages.percent)
        assertEquals("100%", ReaderPageDisplay(23, 24, 24).percent)
        assertEquals("5 / 24", ReaderPageDisplay(5, 5, 24).counter)
        assertEquals("20%", ReaderPageDisplay(5, 5, 24).percent)
    }

    @Test
    fun noPhantomPageAfterTheEndOrBeforeTheFirstRender() {
        assertEquals("—", ReaderPageDisplay(-1, -1, 0).percent)
        assertEquals("—", ReaderPageDisplay(0, 1, 24).counter)
        assertEquals("23 / 23", ReaderPageDisplay(23, 24, 23).counter)
        assertEquals("23", previewPageLabel("5-6", targetIndex = 22, totalPages = 23))
        assertEquals("21-22", previewPageLabel("6-5", targetIndex = 20, totalPages = 23))
    }

    @Test
    fun pendingUploadsOnlyOfferRetryOnlineAndConflictAlwaysRequiresReview() {
        val pending = KomgaProgressSyncStatus.Pending
        assertEquals(ReaderMenuSync.Pending, readerMenuSync(pending, true, false, false, true))
        assertEquals(ReaderMenuSync.Offline, readerMenuSync(pending, false, false, true, true))
        assertEquals(ReaderMenuSync.Sending, readerMenuSync(pending, true, true, true, true))
        assertEquals(ReaderMenuSync.Failed, readerMenuSync(pending, true, false, true, true))
        assertEquals(
            ReaderMenuSync.Review,
            readerMenuSync(KomgaProgressSyncStatus.Conflict, true, false, true, true),
        )
        assertNull(readerMenuSync(null, true, false, true, false))
        assertNull(readerMenuSync(null, false, false, false, true))
        assertEquals(ReaderMenuSync.RetryCheck, readerMenuSync(null, true, false, false, true))
    }
}
