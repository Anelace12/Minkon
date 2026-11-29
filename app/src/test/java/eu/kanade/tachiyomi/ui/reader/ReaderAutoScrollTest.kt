package eu.kanade.tachiyomi.ui.reader

import eu.kanade.domain.ui.freezeAnimatedPages
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderAutoScrollTest {
    @Test
    fun onlyMonochromeWithDisabledMotionFreezesLoopingImages() {
        val values = listOf(false, true)
        val frozen = buildList {
            for (eink in values) for (color in values) for (disable in values) {
                if (freezeAnimatedPages(eink, color, disable)) add(Triple(eink, color, disable))
            }
        }
        assertEquals(listOf(Triple(true, false, true)), frozen)
    }

    @Test
    fun menuStopsPendingTurnAndResumesImmediatelyAtNewInterval() = runTest {
        val interval = MutableStateFlow(3.seconds)
        val active = MutableStateFlow(false)
        var turns = 0
        var pauses = 0
        backgroundScope.launch {
            runReaderAutoScroll(interval, active, onPaused = { pauses++ }) { turns++ }
        }
        runCurrent()
        advanceTimeBy(30_000)
        assertEquals(0, turns)
        active.value = true
        runCurrent()
        assertEquals(1, turns)
        advanceTimeBy(500)
        active.value = false
        runCurrent()
        assertEquals(1, pauses)
        interval.value = 1.seconds
        advanceTimeBy(30_000)
        assertEquals(1, turns)
        active.value = true
        runCurrent()
        assertEquals(2, turns)
        advanceTimeBy(1_001)
        assertEquals(3, turns)
    }
}
