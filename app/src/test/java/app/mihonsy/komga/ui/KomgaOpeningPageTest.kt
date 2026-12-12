package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.ui.reader.resumeIndex
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class KomgaOpeningPageTest {
    @Test
    fun explicitRemoteChoiceRejectsInvalidTargetsAndMapsCompletionToTheLastPage() {
        assertNull(Position(5).resumeIndex(4))
        assertNull(Position(-1).resumeIndex(4))
        assertNull(Position(1).resumeIndex(0))
        assertEquals(0, Position().resumeIndex(4))
        assertEquals(1, Position(2).resumeIndex(4))
        assertEquals(3, Position(4, completed = true).resumeIndex(4))
    }

    @Test
    fun resolvedProgressTakesPrecedenceOverCachedRecentPage() {
        assertEquals(85, komgaOpeningPage(Position(86), fromStart = false, cachedPage = 120))
        assertNull(komgaOpeningPage(Position(186, completed = true), fromStart = false, cachedPage = 120))
    }

    @Test
    fun explicitReadAndUnreadMarksTakePrecedenceOverAnOldChapterPosition() {
        assertEquals(63, komgaOpeningPage(Position(64, true), false, 12, 64))
        assertEquals(63, komgaOpeningPage(Position(1, true), false, 12, 64))
        assertEquals(0, komgaOpeningPage(Position(), false, 12, 64))
        assertEquals(0, komgaOpeningPage(Position(64, true), true, 12, 64))
    }

    @Test
    fun cachedRecentPageCanBeUsedOfflineWithNoSavedPosition() {
        assertEquals(2, komgaOpeningPage(null, fromStart = false, cachedPage = 2))
    }

    @Test
    fun legacyIdentityRequiresOneMatchingAccountAndAnExactBookId() {
        val url = "komga://book/42"
        assertEquals(true, canMigrateLegacyBook(url, "42", "alice", listOf("alice")))
        assertEquals(false, canMigrateLegacyBook(url, "42", "alice", listOf("alice", "bob")))
        assertEquals(false, canMigrateLegacyBook(url, "42", "alice", listOf("bob")))
        assertEquals(false, canMigrateLegacyBook("komga://book/bob/42", "42", "alice", listOf("alice")))
        assertEquals(false, canMigrateLegacyBook(url, "24", "alice", listOf("alice")))
    }

    @Test
    fun readingFromStartOverridesResolvedProgress() {
        assertEquals(0, komgaOpeningPage(Position(86), fromStart = true, cachedPage = 120))
    }
}
