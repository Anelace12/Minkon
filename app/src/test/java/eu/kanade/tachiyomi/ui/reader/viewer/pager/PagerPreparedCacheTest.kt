package eu.kanade.tachiyomi.ui.reader.viewer.pager

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PagerPreparedCacheTest {
    @Test
    fun liveTilesSurviveLruEvictionButNotNewSettingsOrReplacementImages() {
        val cache = PagerPreparedCache(enhancementKey = { "same" })
        val scans = List(5) { ReaderPage(it).apply { status = Page.State.Ready } }
        val page = scans[1]
        val rendered = cache.key(page, null)
        scans.forEach { cache.put(cache.key(it, null), preparedPage("same")) }
        assertNull(cache.get(rendered))
        assertTrue(cache.matchesDisplayedScan(page, rendered, "same"))
        assertFalse(cache.matchesDisplayedScan(page, rendered, "crop"))
        assertFalse(cache.matchesDisplayedScan(page, cache.key(page, scans[2]), "same"))
        page.status = Page.State.Queue
        assertFalse(cache.matchesDisplayedScan(page, rendered, "same"))
        page.resetForReplacement()
        page.status = Page.State.Ready
        assertFalse(cache.matchesDisplayedScan(page, rendered, "same"))
    }

    @Test
    fun replacingEitherPageSeparatesCachedAndInFlightImagesAtTheSameUrl() = runTest {
        val cache = PagerPreparedCache(enhancementKey = { "same" })
        val first = ReaderPage(0)
        val second = ReaderPage(1)
        val single = cache.key(first, null)
        val pair = cache.key(first, second)
        val original = preparedPage("same")
        cache.put(single, original)
        val oldWork = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(pair, "same", oldWork))
        second.resetForReplacement()
        val refreshed = cache.key(first, second)
        assertFalse(pair.matches(first, second))
        assertSame(original, cache.get(cache.key(first, null)))
        val newWork = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(refreshed, "same", newWork))
        cache.put(pair, original)
        cache.endInFlight(pair, "same")
        assertFalse(newWork.isCompleted)
        assertNull(cache.get(refreshed))
        cache.endInFlight(refreshed, "same")
        first.resetForReplacement()
        assertFalse(refreshed.matches(first, second))
        assertNull(cache.get(cache.key(first, null)))
    }

    @Test
    fun changingGrayLevelsSeparatesInFlightWorkAndRejectsStaleResults() = runTest {
        val oldKey = "16-levels"
        val currentKey = "8-levels"
        var activeKey = oldKey
        val cache = PagerPreparedCache(enhancementKey = { activeKey })
        val pages = cache.key(ReaderPage(0), null)
        val oldWork = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(pages, oldKey, oldWork))
        assertSame(oldWork, cache.beginInFlight(pages, oldKey, CompletableDeferred()))

        activeKey = currentKey
        cache.clear()
        val currentWork = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(pages, currentKey, currentWork))

        val current = preparedPage(currentKey)
        cache.put(pages, current)
        cache.put(pages, preparedPage(oldKey))
        cache.endInFlight(pages, oldKey)
        assertNull(oldWork.await())
        assertFalse(currentWork.isCompleted)
        assertSame(current, cache.get(pages))

        cache.endInFlight(pages, currentKey)
        assertSame(current, currentWork.await())
    }

    private fun preparedPage(key: String) = PagerPreparedPage(
        source = Buffer(),
        source2 = null,
        isAnimated = false,
        background = null,
        decodedBitmap = null,
        enhancementMode = 0,
        cropBorders = false,
        enhancementKey = key,
        enhanceElapsedMillis = -1L,
        layoutApplied = true,
    )
}
