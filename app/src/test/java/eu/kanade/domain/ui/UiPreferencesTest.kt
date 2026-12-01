package eu.kanade.domain.ui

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
}
