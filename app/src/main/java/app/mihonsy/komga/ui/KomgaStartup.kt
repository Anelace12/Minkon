package app.mihonsy.komga.ui

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import eu.kanade.tachiyomi.BuildConfig

internal const val KOMGA_STARTUP_TAG = "KomgaStartup"

/** Optional work must not bring down the shelf or survive cancellation. */
internal inline fun <T> optionalStartupTask(block: () -> T): T? = try {
    block()
} catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

internal fun startupTracing() = BuildConfig.DEBUG && Log.isLoggable(KOMGA_STARTUP_TAG, Log.DEBUG)

/** Only log fixed phase names and elapsed time when debug tracing was explicitly enabled. */
internal fun traceStartup(phase: String) {
    if (startupTracing()) {
        val elapsed = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        Log.d(KOMGA_STARTUP_TAG, "stage=$phase elapsedMs=$elapsed")
    }
}

// Main thread only. A process can open the dashboard many times.
private val drawn = mutableSetOf<String>()

/** Frame callbacks must be armed before Android starts drawing. Collect only the
 * visible content actually drawn in that traversal, never placeholders or a list
 * that is merely present in the Compose state. No invalidation or polling. */
internal class ShelfFrames(private val view: View) : ViewTreeObserver.OnPreDrawListener {
    private var frame: MutableList<String>? = null

    override fun onPreDraw(): Boolean {
        frame = null
        if (!startupTracing() || ("cover" in drawn && ("recent" in drawn || "catalogue" in drawn)) ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !view.isHardwareAccelerated
        ) {
            view.viewTreeObserver.removeOnPreDrawListener(this)
        } else {
            val phases = mutableListOf<String>()
            frame = phases
            view.viewTreeObserver.registerFrameCommitCallback { phases.forEach(::traceStartup) }
        }
        return true
    }

    fun record(phase: String) {
        if (drawn.add(phase)) {
            traceStartup(phase + "Draw")
            frame?.add(phase)
        }
    }
}

internal class ShelfDraw(private val frames: ShelfFrames) {
    var imageReady = false
    var coordinates: LayoutCoordinates? = null

    fun recordIfVisible(phase: String) {
        val layout = coordinates
        if (phase !in drawn && (phase != "cover" || imageReady) &&
            layout != null && layout.isAttached && !layout.boundsInWindow().isEmpty
        ) frames.record(phase)
    }
}

internal fun Modifier.traceShelfDraw(probe: ShelfDraw?, phase: String): Modifier {
    if (probe == null) return this
    return onGloballyPositioned { probe.coordinates = it }
        .drawWithContent {
            drawContent()
            probe.recordIfVisible(phase)
        }
}

@Composable
internal fun rememberShelfDraw(key: Any?): ShelfDraw? {
    if (!BuildConfig.DEBUG) return null
    val frames = (LocalActivity.current as? KomgaMainActivity)?.shelfFrames ?: return null
    return remember(frames, key) { ShelfDraw(frames) }
}
