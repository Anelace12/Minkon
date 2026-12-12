package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AndroidCookieJarTest {
    private val url = "https://example.invalid/reader".toHttpUrl()
    private val cookie = Cookie.Builder().hostOnlyDomain(url.host).name("mode").value("mono").build()

    @Test
    fun missingWebViewDoesNotBlockStartupOrPersistResponseCookies() {
        for (failure in listOf(IllegalStateException("No WebView installed"), UnsatisfiedLinkError())) {
            var calls = 0
            val jar = AndroidCookieJar {
                calls++
                throw failure
            }
            assertEquals(0, calls)
            assertTrue(jar.loadForRequest(url).isEmpty())
            jar.saveFromResponse(url, listOf(cookie))
            assertTrue(jar.get(url).isEmpty())
            assertEquals(0, jar.remove(url))
            jar.removeAll()
            assertEquals(1, calls)
        }
    }

    @Test
    fun workingProviderHandlesBothHttpAndWebViewCookies() {
        val manager = mockk<CookieManager>(relaxed = true)
        every { manager.getCookie(url.toString()) } returns "mode=mono; locale=en"
        val jar = AndroidCookieJar { manager }
        jar.saveFromResponse(url, listOf(cookie))
        assertEquals(listOf("mode", "locale"), jar.loadForRequest(url).map { it.name })
        assertEquals(1, jar.remove(url, listOf("locale"), 0))
        jar.removeAll()
        verify(exactly = 1) {
            manager.setCookie(url.toString(), cookie.toString())
            manager.setCookie(url.toString(), "locale=;Max-Age=0")
            manager.removeAllCookies(any())
        }
    }

    @Test
    fun retriesAfterAnUpdateWithoutProbingEveryRequest() {
        var time = 0L
        var calls = 0
        val manager = mockk<CookieManager>()
        every { manager.getCookie(url.toString()) } returns "mode=mono"
        val jar = AndroidCookieJar(now = { time }) {
            if (++calls == 1) throw IllegalStateException("WebView updating")
            manager
        }
        assertTrue(jar.get(url).isEmpty())
        time = TimeUnit.SECONDS.toNanos(59)
        assertTrue(jar.get(url).isEmpty())
        time = TimeUnit.MINUTES.toNanos(1)
        repeat(2) { assertEquals("mono", jar.get(url).single().value) }
        assertEquals(2, calls)
    }

    @Test
    fun doesNotHideFatalErrors() {
        val jar = AndroidCookieJar { throw OutOfMemoryError() }
        assertThrows(OutOfMemoryError::class.java) { jar.loadForRequest(url) }
    }
}
