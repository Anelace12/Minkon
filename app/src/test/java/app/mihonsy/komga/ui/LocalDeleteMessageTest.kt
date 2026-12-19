package app.mihonsy.komga.ui

import eu.kanade.tachiyomi.R
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocalDeleteMessageTest {
    private fun message(selected: Int, failed: Int, cleared: Int) =
        localDeleteMessage(selected, failed, cleared) { resource, count ->
            when (resource) {
                R.plurals.local_delete_failed -> "failed $count"
                R.plurals.local_deleted -> "deleted $count"
                R.plurals.local_history_cleared -> "history $count"
                else -> error("Unexpected deletion result")
            }
        }

    @Test
    fun partialFailureReportsTheFailureFirstAndCountsOnlySuccessfulDeletions() {
        assertEquals("failed 1 · deleted 2 · history 7", message(3, 1, 7))
        assertEquals("failed 2 · deleted 1", message(3, 2, 0))
    }

    @Test
    fun unsuccessfulDeletionDoesNotClaimSuccessOrRemovalOfHistory() {
        assertEquals("failed 2", message(2, 2, 0))
    }

    @Test
    fun oneFolderMayClearManyEntriesOrNone() {
        assertEquals("deleted 1 · history 5", message(1, 0, 5))
        assertEquals("deleted 1", message(1, 0, 0))
    }
}
