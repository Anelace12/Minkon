package eu.kanade.tachiyomi.util.system

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class IReaderPageRippleTest {
    @Test
    fun speedBitsPreserveTheDirectionForEveryRotationAndReadingOrder() {
        val flags = mapOf(RippleSpeed.SLOW to 128, RippleSpeed.STANDARD to 64, RippleSpeed.FAST to 0)
        for ((speed, flag) in flags) {
            for (rotation in 0..3) {
                for (forward in listOf(true, false)) {
                    for (rtl in listOf(true, false)) {
                        val direction = IReaderPageRipple.direction(forward, rtl, rotation)
                        assertEquals(direction + flag, IReaderPageRipple.effectCode(forward, rtl, rotation, speed))
                    }
                }
            }
        }
    }

    @Test
    fun air3ProDirectionFollowsRotationAndReadingOrder() {
        val forward = listOf(1, 3, 2, 4)
        val back = listOf(2, 4, 1, 3)
        for (rotation in forward.indices) {
            assertEquals(forward[rotation], IReaderPageRipple.direction(true, false, rotation))
            assertEquals(back[rotation], IReaderPageRipple.direction(false, false, rotation))
            assertEquals(back[rotation], IReaderPageRipple.direction(true, true, rotation))
            assertEquals(forward[rotation], IReaderPageRipple.direction(false, true, rotation))
        }
    }

    @Test
    fun aFailedEffectDoesNotDisableTheOtherCapability() {
        val both = PanelCapabilities(ripple = true, fullRefresh = true)
        val refreshOnly = PanelCapabilities(ripple = false, fullRefresh = true)
        val rippleOnly = PanelCapabilities(ripple = true, fullRefresh = false)
        assertEquals(refreshOnly, both.available(rippleFailed = true, refreshFailed = false))
        assertEquals(rippleOnly, both.available(rippleFailed = false, refreshFailed = true))
        assertEquals(refreshOnly, refreshOnly.available(rippleFailed = false, refreshFailed = false))
        assertEquals(PanelCapabilities(false, false), rippleOnly.available(rippleFailed = true, refreshFailed = false))
    }
}
