package app.mihonsy.komga.data

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.KomgaProgressSyncStatus
import app.mihonsy.komga.data.sync.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class BookProgressTest {
    private val baseline = Position(12)
    private val local = Position(8)
    private val remote = Position(19)

    @Test
    fun readerReviewRequiresChoiceForRemoteOnlyChangesInEitherDirection() {
        val saved = BookProgress(baseline)
        for (other in listOf(local, remote, Position(), Position(35, completed = true))) {
            assertEquals(BookProgress(baseline, baseline, other), saved.review(other))
        }
        assertEquals(saved, saved.review(baseline))
    }

    @Test
    fun readerReviewKeepsDeferredLocalChangesUntilResolved() {
        val shown = BookProgress(baseline, local, remote)
        assertEquals(shown, shown.review(remote))
        assertEquals(shown.copy(conflict = Position(30)), shown.review(Position(30)))
        assertEquals(BookProgress(local), shown.review(local))
        assertEquals(BookProgress(baseline, baseline, remote), BookProgress(baseline, baseline).review(remote))
    }

    @Test
    fun readerReviewDoesNotTreatAnOrdinaryOfflineEditAsRemoteChange() {
        val edit = BookProgress(baseline, local)
        assertEquals(edit, edit.review(baseline))
        assertEquals(BookProgress(local), edit.review(local))
        val unopened = BookProgress().review(remote)
        assertEquals(remote, unopened.openingPosition)
        assertEquals(null, unopened.localPosition)
        assertEquals(null, unopened.conflict)
    }

    @Test
    fun remoteOnlyChangeCanMoveBackward() {
        assertEquals(BookProgress(local), BookProgress(baseline).observe(local))
    }

    @Test
    fun unchangedRemoteAllowsOfflineRewind() {
        val dirty = BookProgress(baseline, local)
        assertEquals(dirty, dirty.observe(baseline))
        assertEquals(BookProgress(local), dirty.observe(local))
    }

    @Test
    fun concurrentRemoteCompletionAndLocalRewindNeedAChoice() {
        val completed = remote.copy(completed = true)
        assertEquals(BookProgress(baseline, local, completed), BookProgress(baseline, local).observe(completed))
    }

    @Test
    fun revisitingAnEarlierPageOfACompletedBookCanSyncAsInProgress() {
        val completed = Position(73, completed = true)
        val reread = Position(46)
        val pending = BookProgress(completed, reread)

        assertEquals(pending, pending.observe(completed))
        assertEquals(BookProgress(reread), pending.observe(reread))
    }

    @Test
    fun journalStatusDistinguishesPendingUploadConflictAndAcknowledgement() {
        val pending = BookProgress(baseline, local)

        assertEquals(KomgaProgressSyncStatus.Pending, pending.observe(baseline).syncStatus)
        assertEquals(KomgaProgressSyncStatus.Conflict, pending.observe(remote).syncStatus)
        assertEquals(null, pending.observe(local).syncStatus)
    }

    @Test
    fun reopeningACompletedBookClearsExistingFalseConflict() {
        val server = Position(73, completed = true)
        val previous = Position(1, completed = true)
        val reread = Position(46, completed = true)

        assertEquals(BookProgress(server), BookProgress(previous, reread, server).observe(server))
    }

    @Test
    fun loadingAStoredConflictWithoutNetworkClearsOnlyMatchingCompletions() {
        val server = Position(73, completed = true)
        val stored = BookProgress(baseline, Position(46, completed = true), server)
        val unresolved = stored.copy(pending = local)

        assertEquals(BookProgress(server), stored.clearCompletedConflict())
        assertEquals(unresolved, unresolved.clearCompletedConflict())
    }

    @Test
    fun rereadingACompletedBookDoesNotOverrideARealRemoteChange() {
        val previous = Position(73, completed = true)
        val reread = Position(46, completed = true)

        assertEquals(BookProgress(remote), BookProgress(previous, reread).observe(remote))
    }

    @Test
    fun offlineSessionWithoutBaselinePreservesExistingRemote() {
        assertEquals(BookProgress(null, local, remote), BookProgress(pending = local).observe(remote))
        assertEquals(BookProgress(Position(), local), BookProgress(pending = local).observe(Position()))
    }

    @Test
    fun localReversalToBaselineAcceptsRemote() {
        assertEquals(BookProgress(remote), BookProgress(baseline, baseline).observe(remote))
    }

    @Test
    fun serverAndAccountSeparateSameBookIds() {
        val a = KomgaConnection(id = "nas", baseUrl = "https://nas.lan", apiKey = "first")
        assertNotEquals(a.readerScope(), a.copy(apiKey = "second").readerScope())
        assertNotEquals(a.readerScope(), a.copy(baseUrl = "https://nas.lan/other").readerScope())
        assertEquals(a.readerScope(), a.copy(name = "New label").readerScope())
    }
}
