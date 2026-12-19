package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okio.Buffer
import kotlin.math.min

/** Only the full-resolution gap between common scans and SSIV's next sampling step.
 * Cap the allocation at 48 MiB, and never turn an already sampled page into a larger bitmap. */
internal data class OriginalScan(val width: Int, val height: Int) {
    fun fits(viewWidth: Int, viewHeight: Int, dpi: Float, textureLimit: Int): Boolean {
        if (height !in 3328..4096 || width !in 1 until height || height > textureLimit ||
            width.toLong() * height !in 8_000_000L..12_582_912L || viewWidth <= 0 || viewHeight <= 0 ||
            !dpi.isFinite() || dpi <= 0f
        ) return false
        val scale = min(viewWidth.toFloat() / width, viewHeight.toFloat() / height)
        // At a rounded ratio of 5 SSIV 66e0db195d already uses a half-size base.
        // Leave some room for integer rounding of the scaled dimensions.
        return scale * min(180f, dpi) / dpi >= 1f / 4.4f
    }
}

/** This replaces a full-size tile at the existing window size. Four pages
 * (including a replacement) and their display copies use at most 384 MiB.
 * Reserve twice that much here. Extra holders still require a GiB independently. */
internal fun allowOriginalScan(total: Long, available: Long, threshold: Long, lowMemory: Boolean): Boolean =
    !lowMemory && total >= 3584L * 1024 * 1024 &&
        available > threshold && available - threshold >= 768L * 1024 * 1024

/** Strict baseline JFIF subset. Reject colour, EXIF, ICC, progressive and unfamiliar
 * headers. Inspect at most the first 4 KiB without consuming the shared source. */
internal fun originalScanHeader(data: Buffer): OriginalScan? {
    fun octet(index: Long) = data[index].toInt() and 0xff
    fun word(index: Long) = (octet(index) shl 8) or octet(index + 1)
    if (data.size < 24 || word(0) != 0xffd8 || word(data.size - 2) != 0xffd9) return null
    val limit = minOf(data.size - 2, 4096L)
    var offset = 2L
    var scan: OriginalScan? = null
    while (offset + 4 <= limit) {
        val marker = word(offset)
        val size = word(offset + 2)
        val end = offset + 2 + size
        if (size < 2 || end > limit || offset == 2L && marker != 0xffe0) return null
        when (marker) {
            0xffe0 -> if (offset != 2L || size != 16 || word(offset + 4) != 0x4a46 ||
                word(offset + 6) != 0x4946 || octet(offset + 8) != 0
            ) return null
            0xffdb, 0xffc4, 0xffdd -> Unit // quantization, Huffman and restart tables
            0xffc0 -> {
                if (scan != null || size != 11 || octet(offset + 4) != 8 || octet(offset + 9) != 1) return null
                scan = OriginalScan(word(offset + 7), word(offset + 5))
            }
            0xffda -> return scan?.takeIf { size == 8 && octet(offset + 4) == 1 }
            else -> return null
        }
        offset = end
    }
    return null
}

internal fun OriginalScan.decode(context: Context, data: Buffer): Bitmap? {
    val start = SystemClock.uptimeMillis()
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    val allowed = allowOriginalScan(info.totalMem, info.availMem, info.threshold, info.lowMemory)
    val bitmap = if (allowed) {
        try {
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = 1
                inScaled = false
            }
            data.clone().inputStream().use { BitmapFactory.decodeStream(it, null, options) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    } else null
    val valid = bitmap != null && bitmap.width == width && bitmap.height == height &&
        bitmap.config == Bitmap.Config.ARGB_8888
    if (BuildConfig.DEBUG && Log.isLoggable("ReaderMem", Log.DEBUG)) {
        Log.d(
            "ReaderMem",
            "originalScan=$valid allowed=$allowed src=${width}x$height decodeMs=${SystemClock.uptimeMillis() - start}",
        )
    }
    if (!valid) bitmap?.recycle()
    return bitmap.takeIf { valid }
}

/** Keep the result reachable from finally even when dispatch back to Main is
 * cancelled. A successful handoff gives the view sole ownership of the bitmap. */
internal suspend fun offerOriginalScan(
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    decode: () -> Bitmap?,
    accept: (Bitmap) -> Boolean,
): Boolean {
    var pending: Bitmap? = null
    try {
        withContext(dispatcher) { pending = decode() }
        currentCoroutineContext().ensureActive()
        val bitmap = pending ?: return false
        if (!accept(bitmap)) return false
        pending = null
        return true
    } finally {
        pending?.recycle()
    }
}
