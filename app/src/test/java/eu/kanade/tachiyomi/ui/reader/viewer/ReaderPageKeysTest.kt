package eu.kanade.tachiyomi.ui.reader.viewer

import android.view.KeyEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderPageKeysTest {
    private val turns = mutableListOf<String>()
    private val keys = ReaderPageKeys(up = { turns += "up" }, down = { turns += "down" })

    private fun press(
        code: Int,
        action: Int = KeyEvent.ACTION_DOWN,
        repeat: Int = 0,
        time: Long = 1000,
        enabled: Boolean = true,
        inverted: Boolean = false,
        toolbar: Boolean = true,
        downTime: Long = 1000,
        canceled: Boolean = false,
    ) = keys.handle(code, action, repeat, time, enabled, inverted, toolbar, downTime, canceled)

    @Test
    fun volumeKeysConsumeTheWholePressAndTurnOnceEvenIfTheToolbarClosesOnDown() {
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP))
        assertEquals(listOf("down", "up"), turns)
    }

    @Test
    fun disabledVolumeKeysAndUnrelatedKeysPassThrough() {
        for (code in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN)) {
            assertFalse(press(code, enabled = false))
            assertFalse(press(code, KeyEvent.ACTION_UP, enabled = false))
        }
        assertFalse(press(KeyEvent.KEYCODE_VOLUME_MUTE))
        assertFalse(press(KeyEvent.KEYCODE_MENU))
        assertFalse(press(KeyEvent.KEYCODE_DPAD_LEFT))
        assertTrue(turns.isEmpty())
    }

    @Test
    fun dedicatedPageKeysWorkIndependentlyAndRespectTheSameInversion() {
        assertTrue(press(KeyEvent.KEYCODE_PAGE_DOWN, enabled = false, inverted = true))
        assertTrue(press(KeyEvent.KEYCODE_PAGE_UP, enabled = false, inverted = true))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_DOWN, inverted = true))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_UP, inverted = true))
        assertEquals(listOf("up", "down", "up", "down"), turns)
    }

    @Test
    fun longPressConsumesSuppressedRepeatsWithoutDelayingTheNextDistinctPress() {
        val code = KeyEvent.KEYCODE_VOLUME_DOWN
        assertTrue(press(code))
        assertTrue(press(code, repeat = 1, time = 1199))
        assertEquals(1, turns.size)
        assertTrue(press(code, repeat = 2, time = 1200))
        assertTrue(press(code, KeyEvent.ACTION_UP, time = 1201))
        assertTrue(press(code, time = 1210))
        assertEquals(3, turns.size)
    }

    @Test
    fun recoverOnlyDedicatedReleasesWhosePressWasUsedToFocusTheToolbar() {
        assertTrue(press(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.ACTION_UP))
        assertTrue(press(KeyEvent.KEYCODE_PAGE_UP, KeyEvent.ACTION_UP))
        assertTrue(press(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_UP))
        assertTrue(press(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.ACTION_UP, canceled = true))
        assertTrue(press(KeyEvent.KEYCODE_PAGE_UP, KeyEvent.ACTION_UP, toolbar = false))
        assertEquals(listOf("down", "up"), turns)
    }

    @Test
    fun normalAndRepeatedPageKeysNeverTurnAgainOnRelease() {
        val code = KeyEvent.KEYCODE_PAGE_DOWN
        assertTrue(press(code))
        assertTrue(press(code, repeat = 1, time = 1100))
        assertTrue(press(code, KeyEvent.ACTION_UP, time = 1150))
        assertEquals(listOf("down"), turns)
        assertTrue(press(code, KeyEvent.ACTION_UP, time = 1400, downTime = 1300, inverted = true))
        assertEquals(listOf("down", "up"), turns)
    }
}
