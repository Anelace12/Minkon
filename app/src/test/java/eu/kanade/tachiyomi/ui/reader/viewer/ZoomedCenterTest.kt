package eu.kanade.tachiyomi.ui.reader.viewer

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ZoomedCenterTest {
    @Test
    fun anEdgeSwipeCanTurnOnlyWhenTheImageHasNotAlreadyMoved() {
        val start = ZoomedCenter(30f, 10f, 2f)
        assertFalse(start.consumedDrag(start, 8))
        assertFalse(start.consumedDrag(ZoomedCenter(34f, 9f, 2f), 8))
        assertTrue(start.consumedDrag(ZoomedCenter(25f, 10f, 2f), 8))
        assertTrue(start.consumedDrag(ZoomedCenter(30f, 5f, 2f), 8))
    }

    @Test
    fun slopUsesDisplayPixelsAndAnInterruptedZoomDoesNotTurn() {
        val start = ZoomedCenter(300f, 100f, 0.5f)
        assertFalse(start.consumedDrag(ZoomedCenter(314f, 100f, 0.5f), 8))
        assertTrue(start.consumedDrag(ZoomedCenter(320f, 100f, 0.5f), 8))
        assertTrue(start.consumedDrag(ZoomedCenter(300f, 100f, 0.4f), 8))
        assertTrue(start.consumedDrag(null, 8))
    }
}
