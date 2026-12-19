package app.mihonsy.komga.ui

import android.content.Intent
import android.os.Bundle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
import app.mihonsy.komga.data.smb.SmbConnectionStore
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

internal enum class LaunchDestination { SHELF, ONBOARDING, MODE_THEN_SHELF }

internal fun launchDestination(
    modeChosen: Boolean,
    onboardingComplete: Boolean,
    hasSource: () -> Boolean,
): LaunchDestination = when {
    // Main reads the connections itself. Avoid decoding and decrypting them twice on cold start.
    modeChosen && onboardingComplete -> LaunchDestination.SHELF
    !hasSource() -> LaunchDestination.ONBOARDING
    // Upgrades may have sources but no onboarding flag, or still need the display picker.
    modeChosen -> LaunchDestination.SHELF
    else -> LaunchDestination.MODE_THEN_SHELF
}

/**
 * Komga client launcher (M3-1): app entry point that routes to the main
 * tabbed activity when any source is usable, otherwise to the onboarding
 * welcome screen. Replaces Mihon's MainActivity as the MAIN/LAUNCHER target.
 *
 * SY --> Komiho Onboarding: 无任何可用来源时不再强制 KomgaConnectActivity
 * （Komga 已是可选来源），改进欢迎页让用户三选一（Komga/WebDAV/本地）或跳过。
 * SY <--
 */
class KomgaLauncherActivity : KomgaBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        traceStartup("launcher")
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        // A routing Activity has no content of its own. Hand the starting window to its destination.
        splash.setKeepOnScreenCondition { true }
        // Some launchers start this router again over an existing task, especially
        // after a component-only launch. Reveal the reader or shelf already underneath.
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
            return
        }
        val ui = Injekt.get<eu.kanade.domain.ui.UiPreferences>()
        val destination = launchDestination(ui.displayModeChosen.get(), ui.onboardingComplete.get()) {
            KomgaPreferences(applicationContext).hasConnection() ||
                Injekt.get<StoragePreferences>().localSourceRoot.get().isNotBlank() ||
                WebDavConnectionStore.all().isNotEmpty() ||
                SmbConnectionStore.all().isNotEmpty() ||
                Cloud115ConnectionStore.all().isNotEmpty()
        }
        val next = when (destination) {
            LaunchDestination.SHELF -> Intent(this, KomgaMainActivity::class.java)
            LaunchDestination.ONBOARDING -> Intent(this, OnboardingActivity::class.java)
            LaunchDestination.MODE_THEN_SHELF -> Intent(this, OnboardingActivity::class.java)
                .putExtra("sourceReady", true)
        }
        // This handoff is internal to one launch, so do not blend two activity windows.
        traceStartup("routed")
        startActivity(next.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
