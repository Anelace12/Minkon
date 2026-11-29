package app.mihonsy.komga.data

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class BookProgressTest {
    private val baseline = Position(12)
    private val local = Position(8)
    private val remote = Position(19)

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
