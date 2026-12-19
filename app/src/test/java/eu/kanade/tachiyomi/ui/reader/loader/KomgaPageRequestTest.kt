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
    fun rapidStepsExpireEvenWhenTheViewerReselectsTheSamePage() {
        val pace = KomgaTurnPace()
        pace.select(10, 0, 7)
        pace.select(11, 300, 7)
        assertEquals(false, pace.isFast(300, 7))
        pace.select(12, 600, 7)
        assertEquals(true, pace.isFast(600, 7))
        assertEquals(false, pace.isFast(600, 8))
        pace.select(12, 1000, 7)
        assertEquals(true, pace.isFast(1050, 7))
        assertEquals(false, pace.isFast(1051, 7))
        pace.select(13, 1200, 7)
        assertEquals(false, pace.isFast(1200, 7))
    }

    @Test
    fun newDirectionJumpPauseAndNetworkChangeNeedTwoFreshSteps() {
        val pace = KomgaTurnPace()
        fun check(index: Int, time: Long, fast: Boolean, network: Long = 1) {
            pace.select(index, time, network)
            assertEquals(fast, pace.isFast(time, network), "at page $index")
        }
        check(10, 0, false)
        check(11, 300, false)
        check(12, 600, true)
        check(11, 900, false)
        check(10, 1200, true)
        check(8, 1500, false)
        check(7, 1800, false)
        check(6, 2100, true)
        pace.reset()
        check(5, 2200, false)
        check(4, 2400, false)
        check(3, 2700, true)
        check(2, 3000, false, network = 2)
        check(1, 3300, false, network = 2)
        check(0, 3600, true, network = 2)
    }

    @Test
    fun extraTransfersOnlyServeTheCurrentForwardWindow() {
        fun next(
            running: Set<Int>,
            paused: Boolean = false,
            opening: Int? = null,
            parallel: Boolean = true,
            extra: Boolean = true,
            pending: Set<Int> = linkedSetOf(15, 13, 14),
        ) = nextKomgaPageRequest(
            pending, running, setOf(10), paused, opening, listOf(11, 12, 13, 14), parallel, extra,
        )
        val two = setOf(11, 12)
        assertNull(next(two, paused = true))
        assertNull(next(two, opening = 10))
        assertNull(next(two, parallel = false))
        assertNull(next(two, extra = false))
        assertNull(next(two, pending = setOf(9, 15)))
        assertEquals(13, next(two))
        assertEquals(14, next(two + 13))
        assertNull(next(two + 13 + 14, pending = setOf(10)))
    }

    @Test
    fun fullQueueYieldsOnlyTheFarthestNeighborForAMissingVisiblePage() {
        val visible = setOf(11, 12)
        val pending = setOf(12, 13)
        val running = setOf(11, 10, 9, 8)
        assertEquals(8, komgaRequestToYield(pending, running, visible))
        val remaining = running - 8
        assertNull(komgaRequestToYield(pending, remaining, visible))
        assertEquals(12, nextKomgaPageRequest(pending, remaining, visible, prefetchPaused = true))
        assertNull(nextKomgaPageRequest(setOf(13), remaining, visible, prefetchPaused = false))
        assertNull(komgaRequestToYield(setOf(13), running, visible))
    }

    @Test
    fun openingAndAdjacentTurnsHaveFourAheadButJumpsStayBounded() {
        val indices = 0..30
        val opening = KomgaReadAhead().move(emptySet(), setOf(10), indices)
        assertEquals(listOf(10, 11, 12, 9, 13, 14), opening.window(setOf(10), false).toList())
        val turn = opening.move(setOf(10), setOf(11), indices)
        assertEquals(listOf(11, 12, 13, 14, 15, 10), turn.window(setOf(11), false).toList())
        assertEquals(setOf(11), turn.window(setOf(11), true))
        assertEquals(emptySet<Int>(), turn.window(emptySet(), false))
        val jump = turn.move(setOf(11), setOf(24), indices)
        assertEquals(listOf(25, 26), jump.ahead)
        assertEquals(false, jump.sequential)
    }

    @Test
    fun slowTransferCandidateFollowsPhysicalOrderAndNeverChangesTheOrdinaryWindow() {
        val indices = 0..20
        val opening = KomgaReadAhead().move(emptySet(), setOf(8), indices)
        assertNull(opening.fifth)
        val forward = opening.move(setOf(8), setOf(9), indices)
        assertEquals(14, forward.fifth)
        assertEquals(listOf(10, 11, 12, 13), forward.ahead)
        val reverse = forward.move(setOf(9), setOf(8), indices)
        assertEquals(3, reverse.fifth)
        assertEquals(listOf(8, 7, 6, 5, 4, 9), reverse.window(setOf(8), false).toList())
        assertNull(reverse.move(setOf(8), setOf(15), indices).fifth)
        assertNull(reverse.move(setOf(3), setOf(2), indices).fifth)
    }

    @Test
    fun openingKeepsPreviousPagePriorityAndOnlyFillsExtraSlotsWhenIdle() {
        val opening = KomgaReadAhead().move(emptySet(), setOf(10), 0..20)
        val visible = setOf(10)
        val pending = setOf(9, 13, 14)
        assertEquals(false, opening.sequential)
        assertEquals(9, nextKomgaPageRequest(pending, emptySet(), visible, false, ahead = opening.priority))
        assertNull(nextKomgaPageRequest(pending, setOf(12), visible, false, ahead = opening.priority))
        assertEquals(13, nextKomgaPageRequest(pending - 9, emptySet(), visible, false, ahead = opening.priority))
        assertEquals(visible, opening.window(visible, paused = true))
        assertEquals(listOf(1, 2), KomgaReadAhead().move(emptySet(), setOf(0), 0..2).priority)
    }

    @Test
    fun splitHalvesSpreadsAndBookEdgesUsePhysicalFileOrder() {
        val forward = KomgaReadAhead().move(setOf(3, 4), setOf(5, 6), 0..8)
        assertEquals(listOf(5, 6, 7, 8, 4), forward.window(setOf(5, 6), false).toList())
        val reverse = forward.move(setOf(5, 6), setOf(3, 4), 0..8)
        assertEquals(listOf(3, 4, 2, 1, 0, 5), reverse.window(setOf(3, 4), false).toList())
        val half = reverse.move(setOf(3, 4), setOf(2), 0..8).move(setOf(2), setOf(2), 0..8)
        assertEquals(listOf(1, 0), half.ahead)
        assertEquals(true, half.sequential)
    }

    @Test
    fun reversalReordersPendingPagesWithoutDisplacingAnActiveNeighbor() {
        val reverse = KomgaReadAhead().move(setOf(11), setOf(10), 0..30)
        val pending = linkedSetOf(11, 8, 9, 7)
        val visible = setOf(10)
        fun next(running: Set<Int>, paused: Boolean = false) =
            nextKomgaPageRequest(pending, running, visible, paused, ahead = reverse.ahead, parallel = reverse.sequential)
        assertEquals(9, next(emptySet()))
        assertEquals(9, next(setOf(11)))
        assertEquals(8, next(setOf(9)))
        assertNull(next(setOf(8, 9)))
        assertNull(next(setOf(9), paused = true))
        assertNull(komgaRequestToYield(pending, setOf(11, 9), visible))
        pending.retainAll(setOf(11))
        assertNull(next(setOf(9)))
        pending.add(10)
        assertEquals(10, next(setOf(9), paused = true))
    }

    @Test
    fun openingImageStartsAloneEvenWithBoundNeighborsAndASpread() {
        val pending = linkedSetOf(7, 8, 6)
        assertEquals(6, nextKomgaPageRequest(pending, emptySet(), setOf(6), false, openingIndex = 6))
        pending.remove(6)
        assertNull(nextKomgaPageRequest(pending, setOf(6), setOf(6), false, openingIndex = 6))
        assertNull(nextKomgaPageRequest(pending, setOf(6), setOf(6, 7), false, openingIndex = 6))
        assertEquals(7, nextKomgaPageRequest(pending, emptySet(), setOf(6), false))
    }

    @Test
    fun turningPastASlowOpeningImageUsesTheFreeSlotOnlyForTheNewSelection() {
        val pending = linkedSetOf(2, 1)
        for (paused in listOf(false, true)) {
            assertEquals(1, nextKomgaPageRequest(pending, setOf(0), setOf(1), paused, openingIndex = 0))
            assertNull(nextKomgaPageRequest(pending, setOf(0, 1), setOf(2), paused, openingIndex = 0))
            assertNull(nextKomgaPageRequest(setOf(2), setOf(0), setOf(1), paused, openingIndex = 0))
        }
        assertEquals(5, nextKomgaPageRequest(setOf(4, 5), setOf(6), setOf(5), false, openingIndex = 6))
    }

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
    fun refillCommittedDuringOpenIsReadWithoutAnotherRequest(@TempDir directory: File) {
        val image = object : File(directory, "page") {
            override fun exists(): Boolean {
                writeText("refilled")
                return super.exists()
            }
        }
        val stream = openKomgaCachedPage(image) { error("Unexpected reload") }
        assertEquals("refilled", stream.bufferedReader().use { it.readText() })
    }

    @Test
    fun recycledLoaderCannotReloadMissingPage(@TempDir directory: File) {
        assertThrows(FileNotFoundException::class.java) {
            openKomgaCachedPage(directory.resolve("missing")) { false }
        }
    }
}
