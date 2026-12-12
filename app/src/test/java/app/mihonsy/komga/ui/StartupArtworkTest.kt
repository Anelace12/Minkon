package app.mihonsy.komga.ui

import java.io.File
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element

class StartupArtworkTest {
    private val src = listOf(File("src"), File("app/src")).first { File(it, "main/res").isDirectory }
    private val android = "http://schemas.android.com/apk/res/android"

    private fun xml(relative: String) = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
    }.newDocumentBuilder().parse(File(src, relative)).documentElement

    @Test
    fun launcherMarksDistinguishDebugWhileSplashUsesTheStaticMark() {
        for (variant in listOf("main", "debug")) {
            for (icon in listOf("ic_launcher", "ic_launcher_round")) {
                val doc = xml("$variant/res/mipmap-anydpi-v26/$icon.xml")
                val foreground = doc.getElementsByTagName("foreground").item(0) as Element
                val expected = if (variant == "debug") "@drawable/ic_launcher_debug_foreground" else "@drawable/minkon_splash_mark"
                assertEquals(expected, foreground.getAttributeNS(android, "drawable"))
            }
        }
        val day = xml("main/res/drawable/minkon_splash_mark.xml")
        assertEquals("@drawable/ic_launcher_foreground", day.getAttributeNS(android, "src"))
        assertFalse(day.hasAttributeNS(android, "tint"))
        val styles = xml("main/res/values/themes.xml").getElementsByTagName("style")
        val splash = (0 until styles.length).map { styles.item(it) as Element }
            .single { it.getAttribute("name") == "Theme.Tachiyomi.SplashScreen" }
        val items = splash.getElementsByTagName("item")
        val settings = (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("name") to it.textContent }
        assertEquals("@drawable/minkon_splash_mark", settings["windowSplashScreenAnimatedIcon"])
        assertEquals("0", settings["windowSplashScreenAnimationDuration"])
        assertEquals("@color/splash", settings["windowSplashScreenBackground"])
    }

    @Test
    fun regeneratedDebugIconsKeepTheirDarkBackgroundAndDistinctForeground() {
        for (density in listOf("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi")) {
            for (name in listOf("ic_launcher", "ic_launcher_round")) {
                val suffix = "res/mipmap-$density/$name.png"
                val release = ImageIO.read(File(src, "main/$suffix"))
                val debug = ImageIO.read(File(src, "debug/$suffix"))
                assertEquals(release.width, debug.width)
                val x = debug.width / 2
                val y = debug.height / 10
                assertEquals(0xffffff, release.getRGB(x, y) and 0xffffff)
                assertEquals(0x111111, debug.getRGB(x, y) and 0xffffff)
            }
        }
        val folder = File(src, "debug/res/drawable-nodpi")
        val splash = File(folder, "ic_launcher_foreground.png").readBytes()
        assertFalse(splash.contentEquals(File(folder, "ic_launcher_debug_foreground.png").readBytes()))
    }

    @Test
    fun nightMarkUsesIdenticalGeometryAndNoColorGradients() {
        val day = ImageIO.read(File(src, "main/res/drawable-nodpi/ic_launcher_foreground.png"))
        val night = ImageIO.read(File(src, "main/res/drawable-night-nodpi/minkon_splash_mark.png"))
        assertEquals(day.width, night.width)
        assertEquals(day.height, night.height)
        var solidPixels = 0
        for (y in 0 until day.height) for (x in 0 until day.width) {
            val light = day.getRGB(x, y)
            val dark = night.getRGB(x, y)
            assertEquals(light ushr 24, dark ushr 24)
            if (light ushr 24 == 255) {
                solidPixels++
                assertEquals(0x101010, light and 0xffffff)
                assertEquals(0xffffff, dark and 0xffffff)
            }
        }
        assertTrue(solidPixels > 0)
    }
}
