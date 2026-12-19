package app.mihonsy.komga.ui

import app.mihonsy.komga.data.StartupPreferences.Behavior
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class LaunchDestinationTest {
    @Test
    fun explicitNavigationSuppressesAutomaticResumeEvenWithoutATabExtra() {
        for (type in listOf("tag", "genre", "author")) {
            val filter = ShelfFilter("other-account", type, "selected")
            assertEquals(Behavior.RECENT, shelfLaunchBehavior(Behavior.CONTINUE_READING, null, filter))
            assertEquals(Behavior.LAST_SOURCE, shelfLaunchBehavior(Behavior.LAST_SOURCE, null, filter))
        }
        assertEquals(Behavior.RECENT, shelfLaunchBehavior(Behavior.CONTINUE_READING, MainTab.Library.ordinal, null))
        assertEquals(Behavior.CONTINUE_READING, shelfLaunchBehavior(Behavior.CONTINUE_READING, null, null))
    }

    @Test
    fun optionalStartupWorkMayFailButMustRespectCancellation() {
        assertNull(optionalStartupTask<Unit> { throw java.io.IOException() })
        assertNull(optionalStartupTask<Unit> { error("Unable to warm up the image loader") })
        assertThrows(CancellationException::class.java) {
            optionalStartupTask<Unit> { throw CancellationException() }
        }
    }

    @Test
    fun completedSetupSkipsSourceProbeEvenAfterSkippingOrRemovingEverySource() {
        val destination = launchDestination(modeChosen = true, onboardingComplete = true) {
            error("Cold start should let the shelf load the connections")
        }
        assertEquals(LaunchDestination.SHELF, destination)
    }

    @Test
    fun upgradesAndIncompleteSetupKeepTheOriginalModePickerAndSourceSetupDecisions() {
        val flags = listOf(false, true)
        for (mode in flags) for (completed in flags) for (source in flags) {
            var probes = 0
            val actual = launchDestination(mode, completed) {
                probes++
                source
            }
            val expected = when {
                mode && (source || completed) -> LaunchDestination.SHELF
                source -> LaunchDestination.MODE_THEN_SHELF
                else -> LaunchDestination.ONBOARDING
            }
            val state = "mode=$mode completed=$completed source=$source"
            assertEquals(expected, actual, state)
            assertEquals(if (mode && completed) 0 else 1, probes, state)
        }
    }

    @Test
    fun lastSourceStartsOnTheRestoredSourcesContentTab() {
        for (source in SourceKind.entries) {
            val tabs = MainTab.entries.filter { it.visibleFor(source.isFileSource) }
            val target = if (source == SourceKind.Komga) MainTab.Home else MainTab.Browse
            assertEquals(target, initialShelfTab(Behavior.LAST_SOURCE, tabs), source.name)
        }
    }

    @Test
    fun recentAndResumeFallbackNeverStartOnATransientCatalogueOrFileBrowser() {
        for (source in SourceKind.entries) {
            val tabs = MainTab.entries.filter { it.visibleFor(source.isFileSource) }
            assertEquals(MainTab.Sources, initialShelfTab(Behavior.RECENT, tabs), source.name)
            assertEquals(MainTab.Sources, initialShelfTab(Behavior.CONTINUE_READING, tabs), source.name)
            assertEquals(MainTab.Sources, initialShelfTab(Behavior.fromId("removed"), tabs), source.name)
        }
    }
}
