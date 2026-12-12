package eu.kanade.tachiyomi.util.system

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.lang.reflect.Method
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class PanelCapabilities(val ripple: Boolean, val fullRefresh: Boolean) {
    fun available(rippleFailed: Boolean, refreshFailed: Boolean) =
        PanelCapabilities(ripple && !rippleFailed, fullRefresh && !refreshFailed)
}

internal enum class RippleSpeed(val commandBits: Int) {
    SLOW(128), STANDARD(64), FAST(0),
}

/** Arm the next panel update on compatible SmartOS devices. Normal drawing always continues. */
internal object IReaderPageRipple {
    private data class Driver(
        val post: Method?,
        val forceNext: Method?,
        val forceRefresh: Method?,
        val applyFullScreenRefresh: Method?,
    )

    private const val FULL_REFRESH_MODE_GC16 = 0x22
    private const val SUPPRESS_WINDOW_MS = 350L

    val isIReader get() = listOf(Build.BRAND, Build.MANUFACTURER).any { it.equals("iReader", ignoreCase = true) }

    @Volatile
    private var driver: Driver? = null

    /** Called on IO before reading, so capability probing never stalls a page submission. */
    private val detected: Driver? by lazy {
        if (!isIReader) return@lazy null
        runCatching {
            val version = runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, "ro.build.versionCode") as String
            }.getOrNull()?.takeIf(String::isNotBlank) ?: ProcessBuilder("/system/bin/getprop", "ro.build.versionCode")
                .start().inputStream.bufferedReader().use { it.readLine().orEmpty() }
            if ((version.substringBefore('.').toIntOrNull() ?: 0) < 4) return@lazy null
            val type = runCatching { Class.forName("android.eink.EPDCDevice") }.getOrNull()
            val forceRefresh = runCatching { type?.getMethod("forceRefresh", Integer.TYPE) }.getOrNull()
            val applyFullScreenRefresh = runCatching {
                Class.forName("android.eink.api.EinkAPI")
                    .getMethod("applyFullScreenRefresh", Context::class.java)
            }.getOrNull()
            Driver(
                runCatching { type?.getMethod("nativePostCommand", String::class.java) }.getOrNull(),
                runCatching { type?.getMethod("setForceNextPostMode", Integer.TYPE) }.getOrNull(),
                forceRefresh,
                applyFullScreenRefresh,
            )
        }.getOrNull().also {
            android.util.Log.i("Minkon", "SmartOS ripple=${it?.post != null && it.forceNext != null} " +
                "fullRefresh=${it?.forceRefresh != null || it?.applyFullScreenRefresh != null}")
        }
    }

    private val detectedCapabilities = MutableStateFlow<PanelCapabilities?>(null)
    val capabilities = detectedCapabilities.asStateFlow()

    fun detect(): Boolean {
        val capabilities = detected
        driver = capabilities
        val supported = PanelCapabilities(
            ripple = capabilities?.post != null && capabilities.forceNext != null,
            fullRefresh = capabilities?.forceRefresh != null || capabilities?.applyFullScreenRefresh != null,
        )
        detectedCapabilities.update { supported.available(failed, fullRefreshFailed) }
        return supported.ripple && !failed
    }

    @Volatile
    private var failed = false

    @Volatile
    private var fullRefreshFailed = false

    @Volatile
    private var suppressRippleUntilMs = 0L

    internal fun suppressNextRipple(nowMs: Long = SystemClock.uptimeMillis()) {
        suppressRippleUntilMs = nowMs + SUPPRESS_WINDOW_MS
    }

    internal fun consumeRippleSuppression(nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        val until = suppressRippleUntilMs
        if (until <= 0L) return false
        suppressRippleUntilMs = 0L
        return nowMs <= until
    }

    fun prepare(forward: Boolean, rtl: Boolean, rotation: Int, speed: RippleSpeed) {
        if (failed) return
        if (consumeRippleSuppression()) return
        val epdc = driver ?: return
        if (epdc.post == null || epdc.forceNext == null) return
        runCatching {
            epdc.post.invoke(null, "next-effect-type ${effectCode(forward, rtl, rotation, speed)}")
            epdc.forceNext.invoke(null, 0x01000063)
        }.onFailure {
            failed = true
            detectedCapabilities.update { it?.copy(ripple = false) }
            android.util.Log.w("Minkon", "SmartOS page effect unavailable", it)
        }
    }

    fun triggerFullRefresh(context: Context): Boolean {
        if (fullRefreshFailed) return false
        val epdc = driver ?: return false
        return runCatching {
            when {
                epdc.forceRefresh != null -> {
                    epdc.forceRefresh.invoke(null, FULL_REFRESH_MODE_GC16)
                    true
                }
                epdc.applyFullScreenRefresh != null -> {
                    epdc.applyFullScreenRefresh.invoke(null, context.applicationContext)
                    true
                }
                else -> false
            }
        }.onSuccess { triggered ->
            if (triggered) {
                suppressNextRipple()
                android.util.Log.d("Minkon", "SmartOS full refresh invoked")
            }
        }.onFailure {
            fullRefreshFailed = true
            detectedCapabilities.update { it?.copy(fullRefresh = false) }
            android.util.Log.w("Minkon", "SmartOS full refresh unavailable", it)
        }.getOrDefault(false)
    }

    internal fun effectCode(forward: Boolean, rtl: Boolean, rotation: Int, speed: RippleSpeed): Int =
        direction(forward, rtl, rotation) or speed.commandBits

    internal fun direction(forward: Boolean, rtl: Boolean, rotation: Int): Int = when (rotation) {
        Surface.ROTATION_90 -> if (forward != rtl) 3 else 4
        Surface.ROTATION_180 -> if (forward != rtl) 2 else 1
        Surface.ROTATION_270 -> if (forward != rtl) 4 else 3
        else -> if (forward != rtl) 1 else 2
    }
}
