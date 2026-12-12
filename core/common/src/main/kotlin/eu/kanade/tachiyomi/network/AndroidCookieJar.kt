package eu.kanade.tachiyomi.network

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.TimeUnit

class AndroidCookieJar internal constructor(
    private val now: () -> Long = System::nanoTime,
    private val provider: () -> CookieManager?,
) : CookieJar {

    constructor() : this(provider = { CookieManager.getInstance() })

    // Some readers ship without a WebView provider. Don't initialize one during
    // startup or keep a second, unsynchronized store for authenticated cookies.
    private var instance: CookieManager? = null
    private var failedAt: Long? = null

    @get:Synchronized
    private val manager: CookieManager?
        get() {
            instance?.let { return it }
            // WebView can be temporarily unavailable while the system updates it.
            failedAt?.let { if (now() - it < TimeUnit.MINUTES.toNanos(1)) return null }
            instance = try {
                provider()
            } catch (_: RuntimeException) {
                null
            } catch (_: LinkageError) {
                null
            }
            if (instance == null) failedAt = now()
            return instance
        }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val manager = manager ?: return
        val urlString = url.toString()

        cookies.forEach { manager.setCookie(urlString, it.toString()) }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        return get(url)
    }

    fun get(url: HttpUrl): List<Cookie> {
        val cookies = manager?.getCookie(url.toString())

        return if (cookies != null && cookies.isNotEmpty()) {
            cookies.split(";").mapNotNull { Cookie.parse(url, it) }
        } else {
            emptyList()
        }
    }

    fun remove(url: HttpUrl, cookieNames: List<String>? = null, maxAge: Int = -1): Int {
        val manager = manager ?: return 0
        val urlString = url.toString()
        val cookies = manager.getCookie(urlString) ?: return 0

        fun List<String>.filterNames(): List<String> {
            return if (cookieNames != null) {
                this.filter { it in cookieNames }
            } else {
                this
            }
        }

        return cookies.split(";")
            .map { it.substringBefore("=").trim() }
            .filter { it.isNotEmpty() }
            .filterNames()
            .onEach { manager.setCookie(urlString, "$it=;Max-Age=$maxAge") }
            .count()
    }

    fun removeAll() {
        manager?.removeAllCookies {}
    }
}
