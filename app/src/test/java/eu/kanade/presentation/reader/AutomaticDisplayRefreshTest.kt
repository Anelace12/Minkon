package eu.kanade.presentation.reader

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutomaticDisplayRefreshTest {

    @Test
    fun disabledPagesDoNotFlashOrAdvanceInterval() {
        val refresh = AutomaticDisplayRefresh(interval = 2)

        repeat(3) { assertFalse(refresh.onPageChanged(enabled = false)) }
        assertTrue(refresh.onPageChanged(enabled = true))
        repeat(3) { assertFalse(refresh.onPageChanged(enabled = false)) }
        assertFalse(refresh.onPageChanged(enabled = true))
        assertTrue(refresh.onPageChanged(enabled = true))
    }

    @Test
    fun intervalChangeResetsCadenceAndHandlesZero() {
        val refresh = AutomaticDisplayRefresh(interval = 2)
        assertTrue(refresh.onPageChanged(enabled = true))
        refresh.setInterval(0)
        repeat(2) { assertTrue(refresh.onPageChanged(enabled = true)) }
    }
}
