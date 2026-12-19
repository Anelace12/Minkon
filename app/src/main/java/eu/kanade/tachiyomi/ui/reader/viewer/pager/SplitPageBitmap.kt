package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Rect
import android.util.Log
import eu.kanade.tachiyomi.BuildConfig
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil
import java.io.IOException

private const val MIB = 1024L * 1024

internal inline fun logSplit(message: () -> String) {
    if (BuildConfig.DEBUG && Log.isLoggable("ReaderMem", Log.DEBUG)) Log.d("ReaderMem", message())
}

/** Reserve headroom for both neighbours, a replacement, and the GPU's copy of each. */
internal fun fitsSplitBitmap(
    width: Int,
    height: Int,
    textureLimit: Int,
    total: Long,
    available: Long,
    threshold: Long,
    lowMemory: Boolean,
): Boolean {
    if (lowMemory || width !in 1..textureLimit || height !in 1..textureLimit) return false
    // 16 / 24 / 32 MiB per half on typical 2 / 3 / 4 GiB devices after system reservations.
    val tier = when {
        total >= 3584 * MIB -> 32
        total >= 2560 * MIB -> 24
        total >= 1536 * MIB -> 16
        else -> return false
    }
    val pixels = width.toLong() * height
    return pixels <= tier * MIB / 4 && available > threshold && pixels <= (available - threshold) / 32
}

/** Decode at the original resolution. No re-encoding and no reduction of zoom detail. */
@Suppress("DEPRECATION")
internal fun decodeSplitBitmap(context: Context, source: BufferedSource, region: Rect): Bitmap? {
    val manager = context.getSystemService(ActivityManager::class.java) ?: return null
    val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
    val fits = fitsSplitBitmap(
        region.width(), region.height(), ImageUtil.hardwareBitmapThreshold,
        info.totalMem, info.availMem, info.threshold, info.lowMemory,
    )
    if (!fits) return null
    return try {
        val decoder = source.peek().inputStream().use { BitmapRegionDecoder.newInstance(it, false) } ?: return null
        try {
            if (decoder.height != region.height() || decoder.width / 2 != region.width()) return null
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            val bitmap = decoder.decodeRegion(region, options) ?: return null
            if (bitmap.hasAlpha()) {
                // Match the legacy split's white paper, including palette transparency.
                if (!bitmap.isMutable) {
                    bitmap.recycle()
                    return null
                }
                Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            }
            bitmap
        } finally {
            decoder.recycle()
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

// A second tiled neighbour in each direction can overlap decoding and GPU uploads.
// Keep at least a GiB over the system threshold on devices in the 4 GiB tier.
internal fun allowExtraScanNeighbours(total: Long, available: Long, threshold: Long, lowMemory: Boolean): Boolean =
    !lowMemory && total >= 3584 * MIB && available > threshold && available - threshold >= 1024 * MIB

/** After a trim, don't immediately spend the memory freed by dropping two holders.
 * Two 2496 × 3328 ARGB images plus their display copies are about 128 MiB. */
internal class ScanNeighbourBudget {
    private var recovering = false

    fun onPressure() {
        recovering = true
    }

    fun canExpand(total: Long, available: Long, threshold: Long, lowMemory: Boolean): Boolean {
        if (!allowExtraScanNeighbours(total, available, threshold, lowMemory)) {
            onPressure()
            return false
        }
        if (recovering && available - threshold < (1024 + 128) * MIB) return false
        recovering = false
        return true
    }
}

/** The normal three entries are independent of this extra history of decoded halves. */
internal enum class SplitHistory(val maxBytes: Long, val maxEntries: Int, val maxHalfBytes: Long) {
    OFF(0, 0, 0),
    SMALL(16 * MIB, 6, 4 * MIB),
    FULL(192 * MIB, 12, 32 * MIB),
}

/** A small quantized display can use screen-sized halves even if a full scan would be too large. */
internal class SplitNeighbourBudget {
    private val full = ScanNeighbourBudget()
    private var recovering = false

    fun onPressure() {
        full.onPressure()
        recovering = true
    }

    fun choose(
        total: Long,
        available: Long,
        threshold: Long,
        lowMemory: Boolean,
        quantized: Boolean,
        viewportPixels: Long,
    ): SplitHistory {
        if (total >= 3584 * MIB) {
            return if (full.canExpand(total, available, threshold, lowMemory)) SplitHistory.FULL else SplitHistory.OFF
        }
        if (lowMemory || available <= threshold || available - threshold < 512 * MIB) {
            onPressure()
            return SplitHistory.OFF
        }
        if (total < 1280 * MIB || !quantized || viewportPixels !in 1..MIB) return SplitHistory.OFF
        if (recovering && available - threshold < 640 * MIB) return SplitHistory.OFF
        recovering = false
        return SplitHistory.SMALL
    }
}

/** UI_HIDDEN alone is a visibility change. Keep ready tiles for a quick return. */
@Suppress("DEPRECATION")
internal fun shouldTrimExtraScanNeighbours(level: Int): Boolean =
    level in ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW until ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
        level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
