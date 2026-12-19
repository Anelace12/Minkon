package mihon.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@LargeTest
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(TARGET_PACKAGE_NAME) {
            pressHome()
            startActivityAndWait()

            val landing = device.awaitMinkonLanding()
            if (landing == "Display mode") {
                device.clickText("Standard mode")
                device.clickText("Next")
            }
            if (landing != "Recent") {
                device.clickText(if (landing == "Get started") landing else "Skip to bookshelf")
            }
            device.clickTab("Recent")
            // A clean managed device has no accounts. An isolated fixture with
            // a synthetic Komga account also exercises covers and library data.
            val tabs = if (device.hasObject(By.desc("Library"))) {
                listOf("Home", "Library", "Lists")
            } else {
                listOf("Folders", "History", "Bookmarks")
            }
            tabs.forEach { device.clickTab(it) }
            device.clickTab("Settings")
            device.clickText("Reader")
            check(device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE_NAME).text("Header & footer")), 10_000)) {
                "Reader settings did not open"
            }
        }
    }
}

private fun UiDevice.clickTab(label: String) {
    checkNotNull(wait(Until.findObject(By.pkg(TARGET_PACKAGE_NAME).desc(label)), 10_000)) {
        "Missing Minkon tab: $label"
    }.click()
    waitForIdle()
}

private fun UiDevice.clickText(label: String) {
    checkNotNull(wait(Until.findObject(By.pkg(TARGET_PACKAGE_NAME).text(label)), 10_000)) {
        "Missing Minkon action: $label"
    }.click()
    waitForIdle()
}
