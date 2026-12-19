package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Bitmap
import android.graphics.Rect
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.ImageUtil.Side
import java.io.IOException

class PagerPreparedCacheTest {
    @Test
    fun detachedInsertCannotStartAFullSpreadFallbackWhenRegionDecodeIsCancelled() = runTest {
        var fallbackCount = 0
        val holder = launch(start = CoroutineStart.UNDISPATCHED) {
            PagerPagePreparer.tryDecode<Bitmap?> { awaitCancellation() }.getOrNull() ?: fallbackCount++
        }
        holder.cancelAndJoin()
        assertEquals(0, fallbackCount)
    }

    @Test
    fun cancelledRegionDecodeCannotFallBackEvenIfTheCodecReturnsAnErrorOrNull() = runTest {
        var fallbackCount = 0
        for (asException in listOf(false, true)) {
            val holder = launch(start = CoroutineStart.UNDISPATCHED) {
                PagerPagePreparer.tryDecode<Bitmap?> {
                    cancel()
                    if (asException) throw IOException("decoder interrupted")
                    null
                }.getOrNull() ?: fallbackCount++
            }
            holder.join()
            assertTrue(holder.isCancelled)
        }
        assertEquals(0, fallbackCount)
    }

    @Test
    fun onlyDecoderFailureOnAnActivePageCanUseTheFallback() = runTest {
        val failure = IOException("invalid image")
        assertSame(failure, PagerPagePreparer.tryDecode<Bitmap?> { throw failure }.exceptionOrNull())
        assertNull(PagerPagePreparer.tryDecode<Bitmap?> { null }.getOrNull())
        val bitmap = mockk<Bitmap>()
        assertSame(bitmap, PagerPagePreparer.tryDecode { bitmap }.getOrNull())

        val cancelled = CancellationException("cancelled image request")
        val thrown = runCatching { PagerPagePreparer.tryDecode<Bitmap?> { throw cancelled } }
        assertSame(cancelled, thrown.exceptionOrNull())
    }

    @Test
    fun restoringOriginalSettingsResumesInterruptedReadyWithoutAnotherStatusEmission() = runTest {
        val cache = PagerPreparedCache(enhancementKey = { "original" })
        var attempts = 0
        val render = launch(start = CoroutineStart.UNDISPATCHED) {
            cache.renderWhenSettled {
                attempts++
                if (attempts == 1) {
                    cache.beginLayoutChange()
                    cache.beginLayoutChange()
                }
            }
        }
        assertTrue(cache.layoutPending)
        assertEquals(1, attempts)
        assertFalse(render.isCompleted)
        cache.finishLayoutChange()
        render.join()
        assertEquals(2, attempts)
        assertFalse(cache.layoutPending)
    }

    @Test
    fun readyDuringDeferredSettingsWaitsAndDetachedHolderNeverBinds() = runTest {
        val cache = PagerPreparedCache(enhancementKey = { "same" })
        cache.beginLayoutChange()
        var binds = 0
        val active = launch(start = CoroutineStart.UNDISPATCHED) { cache.renderWhenSettled { binds++ } }
        val detached = launch(start = CoroutineStart.UNDISPATCHED) { cache.renderWhenSettled { binds++ } }
        assertEquals(0, binds)
        detached.cancelAndJoin()
        cache.finishLayoutChange()
        active.join()
        assertEquals(1, binds)
    }

    @Test
    fun rotatedWholePageCannotJoinPriorOrientationEvenWithSameSideAndPixelPreferences() = runTest {
        val cache = PagerPreparedCache(enhancementKey = { "same" })
        val page = ReaderPage(0)
        val old = cache.key(page, null)
        val original = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(old, "same", original))

        cache.beginLayoutChange()
        cache.finishLayoutChange()
        val current = cache.key(page, null)
        assertNull(old.side)
        assertNull(current.side)
        val replacement = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(current, "same", replacement))
        val rotated = preparedPage("same")
        cache.put(current, rotated)
        val stale = preparedPage("same")
        cache.put(old, stale)
        cache.endInFlight(old, "same", stale)
        assertNull(original.await())
        assertFalse(replacement.isCompleted)
        assertNull(cache.get(old))
        assertSame(rotated, cache.get(current))
        cache.endInFlight(current, "same", rotated)
        assertSame(rotated, replacement.await())
    }

    @Test
    fun trimDoesNotRepeatRenderOrSplitInFlightWork() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val page = ReaderPage(0)
        var attempts = 0
        cache.renderWhenSettled {
            attempts++
            val key = cache.key(page, null)
            val pending = CompletableDeferred<PagerPreparedPage?>()
            assertNull(cache.beginInFlight(key, "same", pending))
            cache.clear()
            val next = cache.key(page, null)
            assertEquals(key, next)
            assertSame(pending, cache.beginInFlight(next, "same", CompletableDeferred()))
            val ready = half(24, Side.RIGHT)
            cache.endInFlight(key, "same", ready)
            assertSame(ready, pending.await())
            assertNull(cache.get(next))
        }
        assertEquals(1, attempts)
    }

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

    @Test
    fun finishingBetweenLookupAndRegistrationCannotStartADuplicatePreparation() = runTest {
        val cache = PagerPreparedCache(enhancementKey = { "same" })
        val key = cache.key(ReaderPage(0), null)
        val image = preparedPage("same")
        assertNull(cache.get(key))
        cache.put(key, image)
        val completed = cache.beginInFlight(key, "same", CompletableDeferred())
        assertSame(image, completed?.await())
    }

    @Test
    fun failedPngRegionsReachWaitingHoldersOnceAndDoNotBlockAnExplicitRetry() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val key = cache.key(ReaderPage(0), null)
        val oom = OutOfMemoryError("region")
        val failure = preparedPage("same", splitSide = Side.RIGHT, allocationFailure = oom)
        cache.retainSplitHistory(SplitHistory.FULL)
        assertNull(cache.beginInFlight(key, "same", CompletableDeferred()))
        val waiting = cache.beginInFlight(key, "same", CompletableDeferred())
        cache.put(key, failure)
        cache.endInFlight(key, "same", failure)
        assertSame(oom, waiting?.await()?.splitAllocationFailure)
        assertNull(cache.get(key))
        assertNull(cache.beginInFlight(key, "same", CompletableDeferred()))
        val retry = half(8, Side.RIGHT)
        cache.put(key, retry)
        cache.endInFlight(key, "same", retry)
        assertSame(retry, cache.get(key))
    }

    @Test
    fun aLateHalfAfterTrimCanStillSatisfyItsHolderWithoutRepopulatingHistory() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val key = cache.key(ReaderPage(0), null)
        val pending = CompletableDeferred<PagerPreparedPage?>()
        val image = half(24, Side.RIGHT)
        cache.retainSplitHistory(SplitHistory.FULL)
        assertNull(cache.beginInFlight(key, "same", pending))
        val holder = cache.beginInFlight(key, "same", CompletableDeferred())
        assertSame(pending, holder)
        cache.clear()
        cache.endInFlight(key, "same", image)
        assertSame(image, holder?.await())
        cache.put(key, image, input = image)
        assertNull(cache.get(key))
        assertFalse(cache.retainHalves)
        verify(exactly = 0) { image.decodedBitmap!!.recycle() }
    }

    @Test
    fun trimKeepsTiledAndDeferredResultsAvailableButRejectsBothProducerAndHolderWrites() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.LEFT }, enhancementKey = { "same" })
        val page = ReaderPage(0).apply { chapter = mockk() }
        val key = cache.key(page, null)
        val region = preparedPage("same", splitSide = Side.LEFT, region = mockk())
        val raw = preparedPage("same", splitSide = Side.LEFT, layoutApplied = false)
        for (image in listOf(region, raw)) {
            cache.retainSplitHistory(SplitHistory.FULL)
            val generation = cache.generation
            val pending = CompletableDeferred<PagerPreparedPage?>()
            assertNull(cache.beginInFlight(key, "same", pending))
            val holder = cache.beginInFlight(key, "same", CompletableDeferred())
            cache.clear()
            cache.retainSplitHistory(SplitHistory.FULL)
            val late = cache.beginInFlight(key, "same", CompletableDeferred())
            cache.put(key, image, generation)
            cache.endInFlight(key, "same", image)
            assertSame(image, holder?.await())
            assertSame(image, late?.await())
            assertNull(cache.get(key))
            cache.put(key, region, generation, image)
            cache.put(key, region, input = image)
            assertNull(cache.get(key))
            assertTrue(image.needsSplitSlot(page))
            assertFalse(image.needsSplitSlot(InsertPage(page)))
        }
    }

    @Test
    fun compressedSpreadIsPromotedOnceAndAJoiningHolderSharesTheBitmap() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.LEFT }, enhancementKey = { "same" })
        val key = cache.key(ReaderPage(0), null)
        val raw = preparedPage("same", splitSide = Side.LEFT, layoutApplied = false)
        val decoded = half(16, Side.LEFT)
        cache.retainSplitHistory(SplitHistory.FULL)
        cache.put(key, raw)
        assertTrue(raw.pendingSplitDecode)
        assertFalse(decoded.pendingSplitDecode)
        assertFalse(preparedPage("same", layoutApplied = false).pendingSplitDecode)
        assertFalse(preparedPage("same", splitSide = Side.LEFT, region = mockk()).pendingSplitDecode)
        assertSame(raw, cache.beginInFlight(key, "same", CompletableDeferred())?.await())
        val work = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(key, "same", work, promote = raw))
        assertNull(cache.get(key))
        val joining = cache.beginInFlight(key, "same", CompletableDeferred())
        assertSame(work, joining)
        cache.put(key, decoded)
        cache.endInFlight(key, "same", decoded)
        assertSame(decoded, joining?.await())
        assertSame(decoded, cache.get(key))
        // A late speculative task cannot remove a finished result for the same file.
        assertSame(decoded, cache.beginInFlight(key, "same", CompletableDeferred(), promote = raw)?.await())
        assertSame(decoded, cache.get(key))
    }

    @Test
    fun changingSettingsDuringSplitPromotionRejectsBothTheProducerAndTheStagedBytes() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val page = ReaderPage(0)
        val key = cache.key(page, null)
        val raw = preparedPage("same", splitSide = Side.RIGHT, layoutApplied = false)
        cache.put(key, raw)
        val work = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(key, "same", work, promote = raw))
        cache.beginLayoutChange()
        cache.finishLayoutChange()
        val decoded = half(16, Side.RIGHT)
        cache.put(key, decoded)
        cache.endInFlight(key, "same", decoded)
        assertNull(work.await())
        assertNull(cache.get(key))
        assertNull(cache.get(cache.key(page, null)))
    }

    @Test
    fun aHolderMayOnlyPromoteItsOwnLiveInputAndCannotInsertTheWrongSide() = runTest {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val page = ReaderPage(0)
        val key = cache.key(page, null)
        val raw = preparedPage("same", splitSide = Side.RIGHT, layoutApplied = false)
        val finished = half(24, Side.RIGHT)
        assertFalse(finished.decodedAhead)
        assertTrue(finished.needsSplitSlot(page))
        assertFalse(preparedPage("same").needsSplitSlot(page))
        cache.put(key, raw)
        cache.put(key, finished, input = raw, directHit = true)
        assertSame(finished, cache.get(key))
        cache.put(key, half(24, Side.RIGHT), input = raw, directHit = true)
        assertSame(finished, cache.get(key))
        cache.clear()
        val pending = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(key, "same", pending))
        val wrong = preparedPage("same", splitSide = Side.LEFT, region = mockk())
        cache.put(key, wrong)
        cache.endInFlight(key, "same", wrong)
        assertNull(pending.await())
        assertNull(cache.get(key))
    }

    @Test
    fun directLayoutHitChecksSettingsOnceInCacheAndStillRefreshesAccessOrder() {
        var checks = 0
        val cache = PagerPreparedCache(maxSize = 2) {
            checks++
            "same"
        }
        val keys = List(3) { cache.key(ReaderPage(it), null) }
        val first = preparedPage("same")
        cache.put(keys[0], first)
        cache.put(keys[1], preparedPage("same"))
        checks = 0
        val hit = requireNotNull(cache.get(keys[0]))
        assertEquals(1, checks)
        // Restoring a split slot can touch a neighbour before the holder finishes.
        cache.get(keys[1])
        val beforeBind = checks
        cache.put(keys[0], hit, input = hit, directHit = true)
        assertEquals(beforeBind, checks)
        cache.put(keys[2], preparedPage("same"))
        assertNull(cache.get(keys[1]))
        assertSame(first, cache.get(keys[0]))

        // A holder that joined an in-flight producer keeps its write validation.
        val beforeJoin = checks
        cache.put(keys[0], first, input = first)
        assertEquals(beforeJoin + 1, checks)
    }

    @Test
    fun directHitDisplacedByReadAheadIsStillPromotedBeforeHistoryIsReleased() {
        val cache = PagerPreparedCache(maxSize = 1, splitSide = { Side.LEFT }, enhancementKey = { "same" })
        val first = cache.key(ReaderPage(0), null)
        val next = cache.key(ReaderPage(1), null)
        cache.retainSplitHistory(SplitHistory.FULL)
        cache.put(first, half(16, Side.LEFT))
        val hit = requireNotNull(cache.get(first))
        cache.put(next, half(16, Side.LEFT))
        cache.put(first, hit, input = hit, directHit = true)
        cache.retainSplitHistory(SplitHistory.OFF)
        assertSame(hit, cache.get(first))
        assertNull(cache.get(next))
    }

    @Test
    fun smallerHistoryBoundsBothBytesAndCountWithoutDisplacingTheLiveCacheOnTrim() {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val keys = List(11) { cache.key(ReaderPage(it), null) }
        for (size in listOf(1, 4, 5)) {
            cache.clear()
            cache.retainSplitHistory(SplitHistory.SMALL)
            val start = cache.generation
            val halves = keys.map { half(size, Side.RIGHT) }
            keys.indices.forEach { cache.put(keys[it], halves[it]) }
            val extra = when (size) {
                1 -> 6
                4 -> 4
                else -> 0
            }
            for (i in 0 until keys.size - 3 - extra) assertNull(cache.get(keys[i]))
            for (i in keys.size - 3 - extra until keys.size) assertSame(halves[i], cache.get(keys[i]))
            cache.retainSplitHistory(SplitHistory.OFF)
            cache.put(keys.first(), halves.first(), start)
            for (i in keys.indices) {
                if (i < 8) assertNull(cache.get(keys[i])) else assertSame(halves[i], cache.get(keys[i]))
            }
            halves.forEach { verify(exactly = 0) { it.decodedBitmap!!.recycle() } }
        }
    }

    @Test
    fun displacedHalvesAreReusedOnReversalWithoutRecyclingSharedBitmaps() {
        val cache = PagerPreparedCache(splitSide = { Side.LEFT }, enhancementKey = { "same" })
        val keys = List(12) { cache.key(ReaderPage(it), null) }
        val halves = keys.map { half(32, Side.LEFT) }
        cache.retainSplitHistory(SplitHistory.FULL)
        // Three normal entries plus six 32 MiB history entries. Touch the oldest
        // one before the next insertion, as a reader reversing direction would.
        for (i in 0..8) cache.put(keys[i], halves[i])
        assertSame(halves[0], cache.get(keys[0]))
        cache.put(keys[9], halves[9])
        assertNull(cache.get(keys[1]))
        assertSame(halves[0], cache.get(keys[0]))
        for (i in 8 downTo 2) {
            assertSame(halves[i], cache.get(keys[i]))
            cache.put(keys[i], halves[i])
        }
        // Removing the extra budget leaves the ordinary cache intact.
        cache.retainSplitHistory(SplitHistory.OFF)
        for (i in 2..4) assertSame(halves[i], cache.get(keys[i]))
        assertNull(cache.get(keys[5]))
        cache.clear()
        assertNull(cache.get(keys[2]))
        halves.forEach { verify(exactly = 0) { it.decodedBitmap!!.recycle() } }
    }

    @Test
    fun reversingPromotesActualHitsBeforeAnExtraBudgetIsReleased() {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val keys = List(8) { cache.key(ReaderPage(it), null) }
        val halves = keys.map { half(16, Side.RIGHT) }
        cache.retainSplitHistory(SplitHistory.FULL)
        for (i in keys.indices) cache.put(keys[i], halves[i])
        for (i in 4 downTo 2) assertSame(halves[i], cache.get(keys[i]))
        cache.retainSplitHistory(SplitHistory.OFF)
        for (i in 2..4) assertSame(halves[i], cache.get(keys[i]))
        for (i in 5..7) assertNull(cache.get(keys[i]))
    }

    @Test
    fun smallHalvesAreCountLimitedAndNeverExtendTheLifetimeOfOtherFormats() {
        val cache = PagerPreparedCache(splitSide = { Side.RIGHT }, enhancementKey = { "same" })
        val keys = List(17) { cache.key(ReaderPage(it), null) }
        val small = half(4, Side.RIGHT)
        keys.take(4).forEach { cache.put(it, small) }
        assertNull(cache.get(keys[0]))
        cache.clear()
        cache.retainSplitHistory(SplitHistory.FULL)
        cache.put(keys[0], preparedPage("same"))
        keys.slice(1..3).forEach { cache.put(it, small) }
        assertNull(cache.get(keys[0]))
        keys.drop(4).forEach { cache.put(it, small) }
        assertNull(cache.get(keys[1]))
        assertSame(small, cache.get(keys[2]))
        assertSame(small, cache.remove(keys[2]))
        assertNull(cache.get(keys[2]))
        cache.clear()
        assertFalse(cache.retainHalves)
        assertNull(cache.get(keys[3]))
        assertNull(cache.get(keys.last()))
    }

    @Test
    fun historyAndConcurrentWorkRespectSideSettingsAndEdition() = runTest {
        var side = Side.RIGHT
        var settings = "same"
        val cache = PagerPreparedCache(maxSize = 1, splitSide = { side }, enhancementKey = { settings })
        val page = ReaderPage(1).apply { status = Page.State.Ready }
        val first = cache.key(page, null)
        val right = half(24, Side.RIGHT)
        val wait = CompletableDeferred<PagerPreparedPage?>()
        assertNull(cache.beginInFlight(first, settings, wait))
        cache.retainSplitHistory(SplitHistory.FULL)
        cache.put(first, right)
        cache.put(cache.key(ReaderPage(2), null), preparedPage(settings))
        assertTrue(cache.matchesDisplayedScan(page, first, settings))
        side = Side.LEFT
        assertFalse(cache.matchesDisplayedScan(page, first, settings))
        val inverted = cache.key(page, null)
        assertNull(cache.get(inverted))
        assertNull(cache.beginInFlight(inverted, settings, CompletableDeferred()))
        cache.put(inverted, right)
        assertNull(cache.get(inverted))
        cache.endInFlight(inverted, settings)
        assertFalse(wait.isCompleted)
        cache.endInFlight(first, settings)
        assertSame(right, wait.await())
        side = Side.RIGHT
        assertSame(right, cache.get(cache.key(page, null)))
        page.resetForReplacement()
        assertNull(cache.get(cache.key(page, null)))
        settings = "new"
        assertNull(cache.get(first))
        settings = "same"
        assertNull(cache.get(first))
    }

    private fun half(mib: Int, side: Side): PagerPreparedPage {
        val bitmap = mockk<Bitmap>(relaxed = true)
        every { bitmap.allocationByteCount } returns mib * 1024 * 1024
        return preparedPage("same", bitmap, side)
    }

    private fun preparedPage(
        key: String,
        bitmap: Bitmap? = null,
        side: Side? = null,
        splitSide: Side? = side,
        region: Rect? = null,
        layoutApplied: Boolean = true,
        allocationFailure: OutOfMemoryError? = null,
    ) = PagerPreparedPage(
        source = Buffer(),
        source2 = null,
        isAnimated = false,
        background = null,
        decodedBitmap = bitmap,
        decodedHalf = side,
        splitSide = splitSide,
        splitRegion = region,
        splitAllocationFailure = allocationFailure,
        enhancementMode = 0,
        cropBorders = false,
        enhancementKey = key,
        enhanceElapsedMillis = -1L,
        layoutApplied = layoutApplied,
    )
}
