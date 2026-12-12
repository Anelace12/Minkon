package app.mihonsy.komga

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import app.mihonsy.komga.data.KomgaPreferences
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.Locale

// Separate from komga_connection so a backup can restore a language preference
// without replacing this installation's record of the last platform selection.
private const val PLATFORM_STATE = "minkon_app_locale"
private const val LAST_TAG = "last_tag"

/** An empty platform tag is an explicit choice to follow the system after migration. */
internal fun resolveAppLanguage(stored: String?, platform: String, lastPlatform: String?): String = when {
    stored == null -> platform
    lastPlatform == null -> platform.ifEmpty { stored }
    platform != lastPlatform -> platform
    else -> stored // An opted-in display-preference restore may have changed the app value.
}

internal fun languageChoice(locale: Locale?): String = when (locale?.language) {
    "en" -> "en"
    "zh" -> when (locale.script) {
        "Hant" -> "zh-TW"
        "Hans" -> "zh-CN"
        else -> if (locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
    }
    else -> ""
}

/**
 * Keep the bookshelf, reader and optional display-preference backup in sync.
 * Never rewrite a selection made in Android settings when starting the process.
 */
internal fun Context.applyAppLanguageToPlatform(selection: String? = null) {
    reconcileAppLanguage(selection, observeOnly = false)
}

/** A live framework change (including clearing the override) takes effect without a cold start. */
internal fun Context.onPlatformLanguageChanged() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        reconcileAppLanguage(selection = null, observeOnly = true)
    }
}

private fun Context.reconcileAppLanguage(selection: String?, observeOnly: Boolean) {
    val prefs = KomgaPreferences(this)
    try {
        val stored = prefs.storedAppLanguage
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val tag = selection ?: stored.orEmpty()
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
            if (tag != stored) prefs.appLanguage = tag
            return
        }

        val manager = getSystemService(LocaleManager::class.java) ?: return
        val state = getSharedPreferences(PLATFORM_STATE, Context.MODE_PRIVATE)
        val last = state.getString(LAST_TAG, null)
        val locales = manager.applicationLocales
        val platform = languageChoice(if (locales.isEmpty) null else locales[0])
        if (observeOnly && (last == null || last == platform)) return
        val tag = selection ?: resolveAppLanguage(stored, platform, last)
        if (tag != platform) manager.applicationLocales = LocaleList.forLanguageTags(tag)
        if (stored != tag) prefs.appLanguage = tag
        if (last != tag) state.edit { putString(LAST_TAG, tag) }
    } catch (e: RuntimeException) {
        logcat(LogPriority.WARN, e) { "Could not sync the app language" }
    }
}
