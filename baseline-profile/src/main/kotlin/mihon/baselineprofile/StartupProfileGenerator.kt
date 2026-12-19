package mihon.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class StartupProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(
            packageName = TARGET_PACKAGE_NAME,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            device.awaitMinkonLanding()
        }
    }
}

// English profiling AVD. The launch activity redirects immediately, so wait
// for the first usable screen instead of profiling just the launch window.
internal fun UiDevice.awaitMinkonLanding(): String =
    checkNotNull(
        wait(
            Until.findObject(
                By.pkg(TARGET_PACKAGE_NAME).text(Pattern.compile("Display mode|Skip to bookshelf|Get started|Recent")),
            ),
            15_000,
        ),
    ) { "Minkon onboarding or shelf did not appear" }.text
