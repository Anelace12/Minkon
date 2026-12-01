package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IReaderPageRippleSuppressionTest {

    @Test
    fun suppressNextRippleAppliesOnceWithinWindowAndExpires() {
        IReaderPageRipple.consumeRippleSuppression(Long.MAX_VALUE)

        IReaderPageRipple.suppressNextRipple(nowMs = 1_000L)
        assertTrue(IReaderPageRipple.consumeRippleSuppression(nowMs = 1_200L))
        assertFalse(IReaderPageRipple.consumeRippleSuppression(nowMs = 1_200L))

        IReaderPageRipple.suppressNextRipple(nowMs = 2_000L)
        assertFalse(IReaderPageRipple.consumeRippleSuppression(nowMs = 2_500L))
    }
}
