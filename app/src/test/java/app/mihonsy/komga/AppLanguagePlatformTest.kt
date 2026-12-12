package app.mihonsy.komga

import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.backup.KomihoBackup
import app.mihonsy.komga.data.backup.KomihoSync
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

class AppLanguagePlatformTest {
    @Test
    fun firstStartMigratesOnlyWhenThePlatformHasNoLanguage() {
        assertEquals("zh-TW", resolveAppLanguage(null, "zh-TW", "zh-TW"))
        assertEquals("zh-CN", resolveAppLanguage("zh-CN", "", null))
        assertEquals("zh-TW", resolveAppLanguage("en", "zh-TW", null))
        assertEquals("", resolveAppLanguage("", "", null))
    }

    @Test
    fun onlyValidLanguageEntriesWithExplicitDisplayScopeCanBeRestored() {
        val scope = setOf(KomihoSync.CONTENT_DISPLAY_PREFS)
        val followSystem = KomihoBackup.PrefEntry(KomgaPreferences.KEY_APP_LANGUAGE, 0, "")
        assertTrue(KomihoBackup.includesInKomgaPrefs(followSystem, scope))
        assertTrue(KomihoBackup.includesInKomgaPrefs(followSystem.copy(v = "zh-TW"), scope))
        assertFalse(KomihoBackup.includesInKomgaPrefs(followSystem.copy(t = 4, v = "true"), scope))
        assertFalse(KomihoBackup.includesInKomgaPrefs(followSystem.copy(v = "unknown"), scope))
        assertFalse(KomihoBackup.includesInKomgaPrefs(followSystem, setOf(KomihoSync.CONTENT_SOURCE_CONFIG)))
    }

    @Test
    fun respectsAnExternalChangeEvenIfTheAppHadALanguageOrAConcurrentRestore() {
        assertEquals("zh-TW", resolveAppLanguage("", "zh-TW", ""))
        assertEquals("", resolveAppLanguage("zh-TW", "", "zh-TW"))
        assertEquals("en", resolveAppLanguage("zh-CN", "en", "zh-TW"))
    }

    @Test
    fun restoresTheLocalPreferenceWhenThePlatformHasNotChanged() {
        assertEquals("zh-CN", resolveAppLanguage("zh-CN", "en", "en"))
        assertEquals("", resolveAppLanguage("", "en", "en"))
        assertEquals("en", resolveAppLanguage("en", "en", "en"))
    }

    @Test
    fun mapsRegionAndScriptToTheSameChoicesShownInSettings() {
        assertEquals("", languageChoice(null))
        assertEquals("en", languageChoice(Locale.forLanguageTag("en-GB")))
        assertEquals("zh-TW", languageChoice(Locale.forLanguageTag("zh-Hant")))
        assertEquals("zh-TW", languageChoice(Locale.forLanguageTag("zh-HK")))
        assertEquals("zh-CN", languageChoice(Locale.forLanguageTag("zh-Hans-TW")))
        assertEquals("zh-CN", languageChoice(Locale.forLanguageTag("zh-CN")))
    }
}
