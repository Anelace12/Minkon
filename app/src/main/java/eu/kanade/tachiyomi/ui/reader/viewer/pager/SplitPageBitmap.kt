package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Rect
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil
import java.io.IOException

private const val MIB = 1024L * 1024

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
