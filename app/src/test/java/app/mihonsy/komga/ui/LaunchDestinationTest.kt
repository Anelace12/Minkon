package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LaunchDestinationTest {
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
}
