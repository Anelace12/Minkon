package eu.kanade.tachiyomi.ui.reader.benchmark

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import android.view.Window
import androidx.compose.runtime.withFrameNanos
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.sqrt

/** Capture just the reader's window, excluding the HUD, navigation overlay and the settings dialog. */
internal suspend fun captureReaderViewport(window: Window, viewer: View, controls: View, navigation: View): Bitmap {
    val location = IntArray(2)
    viewer.getLocationInWindow(location)
    val area = Rect(
        location[0] + viewer.paddingLeft, location[1] + viewer.paddingTop,
        location[0] + viewer.width - viewer.paddingRight, location[1] + viewer.height - viewer.paddingBottom,
    )
    val error = viewer.context.getString(R.string.bench_capture_failed)
    check(viewer.isShown && !area.isEmpty) { error }
    val controlAlpha = controls.alpha
    val navAlpha = navigation.alpha
    controls.alpha = 0f
    navigation.alpha = 0f
    try {
        // Let the window submit a frame with the controls hidden before requesting its pixels.
        repeat(2) { withFrameNanos { } }
        val factor = min(1.0, sqrt(2_800_000.0 / (area.width().toDouble() * area.height())))
        val bitmap = Bitmap.createBitmap(
            (area.width() * factor).toInt().coerceAtLeast(1),
            (area.height() * factor).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        return suspendCancellableCoroutine { continuation ->
            try {
                PixelCopy.request(window, area, bitmap, { status ->
                    if (status == PixelCopy.SUCCESS && continuation.isActive) {
                        continuation.resume(bitmap) { _, abandoned, _ -> abandoned.recycle() }
                    } else {
                        bitmap.recycle()
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException(error))
                    }
                }, Handler(Looper.getMainLooper()))
            } catch (failure: RuntimeException) {
                bitmap.recycle()
                continuation.resumeWithException(failure)
            }
        }
    } finally {
        controls.alpha = controlAlpha
        navigation.alpha = navAlpha
    }
}
