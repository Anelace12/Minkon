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
    fun evictedVisiblePageDisplacesOneRetainedTransfer() {
        // At page 10, page 11 was ready, allowing 12 to prefetch beside the visible transfer.
        // Turning to 11 retains 10 and 12, then reading 11 discovers its disk file was evicted.
        val visible = setOf(11)
        val running = linkedSetOf(10, 12)
        assertEquals(12, komgaRequestToYield(setOf(11), running, visible))
        assertEquals(11, nextKomgaPageRequest(setOf(11, 12), setOf(10), visible, false))
        assertNull(komgaRequestToYield(setOf(12), setOf(10, 11), visible))
        assertNull(komgaRequestToYield(setOf(12), setOf(10, 11), setOf(11, 12)))
        assertEquals(13, komgaRequestToYield(setOf(11), linkedSetOf(13, 10), visible))
    }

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
