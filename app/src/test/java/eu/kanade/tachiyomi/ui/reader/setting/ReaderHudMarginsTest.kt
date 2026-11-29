package eu.kanade.tachiyomi.ui.reader.setting

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReaderHudMarginsTest {
    @Test
    fun legacyAxisMarginsExpandSymmetricallyWithoutChangingOtherFields() {
        val fallback = ReaderHudLayout.defaults(false)
        val raw = "reserve;9,17,ABCDEF;2,4,auto;v2|PAGE,BOTTOM_CENTER,true,19,123456"
        val restored = ReaderHudLayout.decode(raw, fallback)

        assertEquals(HudBandStyle(9, 9, 17, 17, 0xABCDEF), restored.header)
        assertEquals(HudBandStyle(2, 2, 4, 4), restored.footer)
        assertEquals(true, restored.reserve)
        assertEquals(HudItem(HudField.PAGE, HudSlot.BOTTOM_CENTER, true, 19, 0x123456), restored.items.single())
    }

    @Test
    fun asymmetricHeaderAndFooterSurviveBackupRoundTrip() {
        val fallback = ReaderHudLayout.defaults(true)
        val configured = fallback
            .withBand(0, HudBandStyle(top = 1, bottom = 2, left = 3, right = 4, background = 0xABCDEF))
            .withBand(1, HudBandStyle(top = 5, bottom = 6, left = 7, right = 8))
        val encoded = configured.encode()

        assertEquals("1,3,ABCDEF,2,4", encoded.substringAfter(';').substringBefore(';'))
        assertEquals(configured, ReaderHudLayout.decode(encoded, fallback))
    }

    @Test
    fun newMarginsClampEachSideIndependently() {
        val style = HudBandStyle.decode("-1,40,000000,13,bad")
        assertEquals(HudBandStyle(0, 13, 32, 8, 0), style)
    }
}
