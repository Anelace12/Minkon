package eu.kanade.tachiyomi.ui.reader.loader

import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.FileNotFoundException

class KomgaPageRequestTest {

    @Test
    fun queuedPrefetchUsesAvailableSlotWhenSelected() {
        val pending = linkedSetOf(3, 4)
        val running = setOf(2)
        assertNull(nextKomgaPageRequest(pending, running, setOf(1), prefetchPaused = false))
        assertEquals(4, nextKomgaPageRequest(pending, running, setOf(4), prefetchPaused = false))
        assertEquals(4, nextKomgaPageRequest(pending, running, setOf(4), prefetchPaused = true))
    }

    @Test
    fun activeTransferIsReusedAndSelectedPairGetsPriority() {
        val pending = linkedSetOf(3, 2, 4)
        assertEquals(4, nextKomgaPageRequest(pending, setOf(2), setOf(2, 4), prefetchPaused = false))
        assertNull(nextKomgaPageRequest(pending, setOf(2, 4), setOf(2, 4), prefetchPaused = false))
    }

    @Test
    fun evictedPageReadQueuesReplacementAndCanBeReadAgain(@TempDir directory: File) {
        val image = directory.resolve("page")
        assertThrows(CancellationException::class.java) {
            openKomgaCachedPage(image) {
                image.writeText("replacement")
                true
            }
        }
        assertEquals("replacement", openKomgaCachedPage(image) { error("Unexpected reload") }.bufferedReader().use { it.readText() })
    }

    @Test
    fun recycledLoaderCannotReloadMissingPage(@TempDir directory: File) {
        assertThrows(FileNotFoundException::class.java) {
            openKomgaCachedPage(directory.resolve("missing")) { false }
        }
    }
}
