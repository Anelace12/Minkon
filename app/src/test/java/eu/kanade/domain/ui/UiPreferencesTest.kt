package eu.kanade.domain.ui

import eu.kanade.tachiyomi.util.eink.EinkGray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class UiPreferencesTest {
    @Test
    fun `monochrome quantization defaults to 16 and can be disabled independently`() {
        val prefs = UiPreferences(InMemoryPreferenceStore())
        prefs.einkMode.set(true)

        assertTrue(prefs.isEinkGrayscaleActive)
        assertEquals(16, prefs.einkGrayLevelsOrDefault())

        prefs.einkGrayLevels.set(8)
        prefs.einkMonochromeQuantization.set(false)
        assertFalse(prefs.isEinkGrayscaleActive)
        assertTrue(prefs.isMonochromeEink)
        assertTrue(prefs.freezeAnimatedPages)

        prefs.einkColorDisplay.set(true)
        assertFalse(prefs.isEinkGrayscaleActive)
        prefs.einkRenderGrayscale.set(true)
        assertTrue(prefs.isEinkGrayscaleActive)
        assertEquals(8, prefs.einkGrayLevelsOrDefault())

        prefs.einkColorDisplay.set(false)
        assertFalse(prefs.isEinkGrayscaleActive)
        prefs.einkMonochromeQuantization.set(true)
        assertTrue(prefs.isEinkGrayscaleActive)
        assertEquals(8, prefs.einkGrayLevelsOrDefault())
    }

    @Test
    fun `gray quantization config keeps the chosen curve when quantization is toggled`() {
        val store = InMemoryPreferenceStore()
        val prefs = UiPreferences(store)
        prefs.einkMode.set(true)
        assertEquals(EinkGray.Config(keepColorPages = false), prefs.einkGrayConfig())

        prefs.einkGrayCurve.set(EinkGray.Curve.SHADOW_LIFT)
        prefs.einkGrayLevels.set(8)
        prefs.einkMonochromeQuantization.set(false)
        assertFalse(prefs.isEinkGrayscaleActive)

        prefs.einkMonochromeQuantization.set(true)
        assertEquals(
            EinkGray.Config(levels = 8, keepColorPages = false, curve = EinkGray.Curve.SHADOW_LIFT),
            prefs.einkGrayConfig(),
        )

        prefs.einkColorDisplay.set(true)
        prefs.einkRenderGrayscale.set(true)
        assertEquals(
            EinkGray.Config(levels = 8, keepColorPages = true, curve = EinkGray.Curve.SHADOW_LIFT),
            prefs.einkGrayConfig(),
        )
    }
}
