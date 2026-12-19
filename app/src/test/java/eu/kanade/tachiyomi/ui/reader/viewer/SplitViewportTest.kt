package eu.kanade.tachiyomi.ui.reader.viewer

import android.view.View
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SplitViewportTest {
    private val image = mockk<View>(relaxed = true)
    private val changes = slot<View.OnLayoutChangeListener>()

    @Test
    fun measuredNeighbourNeedsNoExtraLayout() = runTest {
        every { image.width } returns 720
        every { image.height } returns 960
        image.awaitSplitLayout()
        verify(exactly = 0) { image.addOnLayoutChangeListener(any()) }
    }

    @Test
    fun viewportNeedsBothDimensionsAndIsBoundOnlyOnce() = runTest {
        var binds = 0
        val job = launch { image.awaitSplitLayout(); binds++ }
        testScheduler.runCurrent()
        verify { image.addOnLayoutChangeListener(capture(changes)) }
        val listener = changes.captured
        listener.onLayoutChange(image, 20, 10, 740, 10, 0, 0, 0, 0)
        listener.onLayoutChange(image, 20, 10, 20, 970, 0, 0, 0, 0)
        testScheduler.runCurrent()
        assertEquals(0, binds)
        repeat(2) { listener.onLayoutChange(image, 20, 10, 740, 970, 0, 0, 0, 0) }
        job.join()
        assertEquals(1, binds)
        verify(exactly = 1) { image.removeOnLayoutChangeListener(listener) }
    }

    @Test
    fun discardedHolderDropsTheListenerAndCannotShowTheOldHalf() = runTest {
        var binds = 0
        val job = launch { image.awaitSplitLayout(); binds++ }
        testScheduler.runCurrent()
        verify { image.addOnLayoutChangeListener(capture(changes)) }
        job.cancelAndJoin()
        verify(exactly = 1) { image.removeOnLayoutChangeListener(changes.captured) }
        changes.captured.onLayoutChange(image, 0, 0, 720, 960, 0, 0, 0, 0)
        testScheduler.runCurrent()
        assertEquals(0, binds)
    }
}
