package eu.kanade.tachiyomi.util.system

import android.os.Build
import android.view.Surface
import java.lang.reflect.Method

internal enum class RippleSpeed(val commandBits: Int) {
    SLOW(128), STANDARD(64), FAST(0),
}

/** Arm the next panel update on compatible SmartOS devices. Normal drawing always continues. */
internal object IReaderPageRipple {
    private data class Driver(val post: Method, val forceNext: Method)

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
            val type = Class.forName("android.eink.EPDCDevice")
            Driver(
                type.getMethod("nativePostCommand", String::class.java),
                type.getMethod("setForceNextPostMode", Integer.TYPE),
            )
        }.getOrNull()
    }
    fun detect(): Boolean {
        driver = detected
        return driver != null
    }

    private var failed = false

    fun prepare(forward: Boolean, rtl: Boolean, rotation: Int, speed: RippleSpeed) {
        if (failed) return
        val epdc = driver ?: return
        runCatching {
            epdc.post.invoke(null, "next-effect-type ${effectCode(forward, rtl, rotation, speed)}")
            epdc.forceNext.invoke(null, 0x01000063)
        }.onFailure {
            failed = true
            android.util.Log.w("Minkon", "SmartOS page effect unavailable", it)
        }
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
