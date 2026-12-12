package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class KomgaProgressJournalTest {

    @Test
    fun acknowledgedPatchRetainsNewerLocalEditAfterRestart() {
        val entry = BookProgress(baseline = Position(2), sending = Position(3), pending = Position(4))
        assertEquals(BookProgress(baseline = Position(3), pending = Position(4)), entry.observe(Position(3)))
        assertEquals(Position(9), entry.observe(Position(9)).conflict)
    }

    @Test
    fun returningToBaselineDuringPatchKeepsLocalEdit() {
        val entry = BookProgress(baseline = Position(2), sending = Position(3), pending = Position(2))
        assertEquals(entry, entry.observe(Position(2)))
        assertEquals(BookProgress(baseline = Position(3), pending = Position(2)), entry.observe(Position(3)))
    }

    @Test
    fun shouldDropKomgaProgressRetryDropsAuthAndClientErrorsButCapsTransientErrors() {
        assertTrue(shouldDropKomgaProgressRetry(KomgaAuthException("401"), runAttemptCount = 0))
        assertTrue(shouldDropKomgaProgressRetry(javax.net.ssl.SSLException("TLS"), runAttemptCount = 0))
        assertTrue(shouldDropKomgaProgressRetry(KomgaException("400", 400), runAttemptCount = 0))
        assertTrue(shouldDropKomgaProgressRetry(KomgaException("404", 404), runAttemptCount = 1))

        assertFalse(shouldDropKomgaProgressRetry(KomgaException("408", 408), runAttemptCount = 0))
        assertFalse(shouldDropKomgaProgressRetry(KomgaException("429", 429), runAttemptCount = 2))
        assertFalse(shouldDropKomgaProgressRetry(KomgaException("503", 503), runAttemptCount = 3))
        assertTrue(shouldDropKomgaProgressRetry(KomgaException("503", 503), runAttemptCount = 4))

        assertFalse(shouldDropKomgaProgressRetry(IOException("offline"), runAttemptCount = 3))
        assertTrue(shouldDropKomgaProgressRetry(IOException("offline"), runAttemptCount = 4))
    }

    @Test
    fun restartRemovesLegacyIndexMetadataAndReadsJournalEntries() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        val raw = """{"baseline":{"page":4}}"""
        every { prefs.all } returns mapOf("book" to raw, "__pending_keys__" to setOf("book"))
        every { prefs.edit() } returns editor
        every { editor.remove("__pending_keys__") } returns editor
        every { editor.apply() } just runs
        every { prefs.getString("book", null) } returns raw
        val context = mockk<Context>()
        every { context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE) } returns prefs

        ProgressJournal(context).resumePending()

        verify { editor.remove("__pending_keys__") }
        verify { editor.apply() }
        verify { prefs.getString("book", null) }
    }

    @Test
    fun readReturnsDefaultOnCorruptJson() {
        val prefs = mockk<SharedPreferences>()
        every { prefs.getString("k1", null) } returns "{not-valid-json"
        val context = mockk<Context>()
        every { context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE) } returns prefs

        val journal = ProgressJournal(context)
        assertEquals(BookProgress(), journal.read("k1"))
    }

    @Test
    fun seedAllBatchesMissingKeysInSingleTransaction() {
        val store = mutableMapOf("existing" to "{}")
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            store[firstArg()] = secondArg()
            editor
        }
        every { editor.apply() } just runs

        val prefs = mockk<SharedPreferences>()
        every { prefs.contains(any()) } answers { store.containsKey(firstArg()) }
        every { prefs.getString(any(), null) } answers { store[firstArg<String>()] }
        every { prefs.edit() } returns editor

        val context = mockk<Context>()
        every { context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE) } returns prefs

        val journal = ProgressJournal(context)
        journal.seedAll(
            mapOf(
                "existing" to Position(5, false),
                "unopened" to Position(),
                "b1" to Position(1, false),
                "b2" to Position(12, true),
            ),
        )

        verify(exactly = 1) { prefs.edit() }
        verify(exactly = 1) { editor.apply() }
        assertEquals("{}", store["existing"])
        assertEquals(null, store["unopened"])
        assertTrue(store.containsKey("b1"))
        assertTrue(store.containsKey("b2"))
    }
}
