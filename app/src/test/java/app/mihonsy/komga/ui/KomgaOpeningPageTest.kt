package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class KomgaOpeningPageTest {
    @Test
    fun resolvedProgressTakesPrecedenceOverCachedRecentPage() {
        assertEquals(85, komgaOpeningPage(Position(86), fromStart = false, cachedPage = 120))
        assertNull(komgaOpeningPage(Position(186, completed = true), fromStart = false, cachedPage = 120))
    }

    @Test
    fun cachedRecentPageCanBeUsedOfflineWithNoSavedPosition() {
        assertEquals(2, komgaOpeningPage(null, fromStart = false, cachedPage = 2))
    }

    @Test
    fun readingFromStartOverridesResolvedProgress() {
        assertEquals(0, komgaOpeningPage(Position(86), fromStart = true, cachedPage = 120))
    }
}
