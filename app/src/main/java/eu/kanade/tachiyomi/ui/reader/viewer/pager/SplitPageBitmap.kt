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
import androidx.core.graphics.createBitmap
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.data.coil.PngHalf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.BufferedSource
import tachiyomi.core.common.util.system.ImageUtil
import java.io.IOException

private const val MIB = 1024L * 1024

internal inline fun logSplit(message: () -> String) {
    if (BuildConfig.DEBUG && Log.isLoggable("ReaderMem", Log.DEBUG)) Log.d("ReaderMem", message())
}

/** Reserve headroom for both neighbours, a replacement, and the GPU's copy of each. */
private fun splitPixelLimit(
    total: Long,
    available: Long,
    threshold: Long,
    lowMemory: Boolean,
): Long {
    if (lowMemory || available <= threshold) return 0L
    // 16 / 24 / 32 MiB per half on typical 2 / 3 / 4 GiB devices after system reservations.
    val tier = when {
        total >= 3584 * MIB -> 32
        total >= 2560 * MIB -> 24
        total >= 1536 * MIB -> 16
        else -> return 0L
    }
    return minOf(tier * MIB / 4, (available - threshold) / 32)
}

internal fun fitsSplitBitmap(
    width: Int,
    height: Int,
    textureLimit: Int,
    total: Long,
    available: Long,
    threshold: Long,
    lowMemory: Boolean,
): Boolean = width in 1..textureLimit && height in 1..textureLimit &&
    width.toLong() * height <= splitPixelLimit(total, available, threshold, lowMemory)

/** JPEG can fall back to zoomable tiles. PNG needs the platform codec for tRNS white paper.
 * Keep the most detail that fits, up to four times the viewport pixel count when sampled. */
internal fun splitBitmapSample(
    width: Int,
    height: Int,
    textureLimit: Int,
    total: Long,
    available: Long,
    threshold: Long,
    lowMemory: Boolean,
    png: Boolean,
    viewportPixels: Long,
): Int? {
    if (fitsSplitBitmap(width, height, textureLimit, total, available, threshold, lowMemory)) return 1
    if (!png || width <= 0 || height <= 0 || textureLimit <= 0) return null
    val screen = viewportPixels.coerceIn(MIB / 2, 8 * MIB)
    // Below the original-size tiers use at most 8 MiB. Under pressure a single
    // screen (at most 4 MiB) is safer than decoding a full spread to split it.
    val budget = if (total in 1L until 1536 * MIB && !lowMemory && available > threshold) {
        minOf(2 * MIB, (available - threshold) / 32)
    } else {
        splitPixelLimit(total, available, threshold, lowMemory)
    }
    val limit = budget.coerceIn(minOf(screen, MIB), 4 * screen)
    var sample = 1
    while (true) {
        val w = 1 + (width - 1) / sample
        val h = 1 + (height - 1) / sample
        if (w <= textureLimit && h <= textureLimit && w.toLong() * h <= limit) return sample
        if (sample > Int.MAX_VALUE / 2) return null
        sample *= 2
    }
}

/** A failed allocation permits one smaller region, never a larger whole-image fallback. */
internal suspend inline fun <T : Any> decodePngRegion(sample: Int, decode: (Int) -> T?): T? {
    currentCoroutineContext().ensureActive()
    try {
        return decode(sample)
    } catch (oom: OutOfMemoryError) {
        currentCoroutineContext().ensureActive()
        if (sample > Int.MAX_VALUE / 2) throw oom
        return try {
            decode(sample * 2) ?: throw oom
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw oom
        }
    }
}

/** The region is still private. Discard it before retrying if compositing fails. */
private fun Bitmap.onWhitePaper(): Bitmap {
    if (!hasAlpha()) return this
    if (!isMutable) {
        // Region codecs on some Android versions ignore inMutable. Composite
        // only this sampled half and release the private decoder output.
        try {
            val paper = createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                paper.density = density
                paper.eraseColor(Color.WHITE)
                Canvas(paper).drawBitmap(this, 0f, 0f, null)
                return paper
            } catch (error: Throwable) {
                paper.recycle()
                throw error
            }
        } finally {
            recycle()
        }
    }
    try {
        Canvas(this).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
        return this
    } catch (error: Throwable) {
        recycle()
        throw error
    }
}

@Suppress("DEPRECATION")
internal suspend fun decodeSplitBitmap(
    context: Context,
    source: BufferedSource,
    region: Rect,
    png: PngHalf?,
    viewportPixels: Long,
): Bitmap? {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
    val sample = splitBitmapSample(
        region.width(), region.height(), ImageUtil.hardwareBitmapThreshold,
        info.totalMem, info.availMem, info.threshold, info.lowMemory, png != null, viewportPixels,
    ) ?: return null
    return try {
        val decoder = source.peek().inputStream().use { BitmapRegionDecoder.newInstance(it, false) } ?: return null
        try {
            if (decoder.height != region.height() || decoder.width / 2 != region.width()) return null
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            val bitmap = if (png == null) {
                decoder.decodeRegion(region, options)
            } else {
                decodePngRegion(sample) { scale ->
                    options.inSampleSize = scale
                    val half = decoder.decodeRegion(region, options) ?: run {
                        logSplit { "splitPngRejected=decoder sample=$scale" }
                        return@decodePngRegion null
                    }
                    if (!png.accepts(half.width, half.height, scale)) {
                        logSplit { "splitPngRejected=bounds sample=$scale w=${half.width} h=${half.height}" }
                        half.recycle()
                        return@decodePngRegion null
                    }
                    if (!half.isMutable && half.hasAlpha()) logSplit { "splitPngComposite=copy" }
                    half.onWhitePaper()
                }
            } ?: return null
            if (png != null) logSplit { "splitPngSample=${options.inSampleSize} bytes=${bitmap.allocationByteCount}" }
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
