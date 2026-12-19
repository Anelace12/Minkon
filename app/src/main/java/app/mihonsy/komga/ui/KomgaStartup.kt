package app.mihonsy.komga.ui

import android.os.Process
import android.os.SystemClock
import android.util.Log
import eu.kanade.tachiyomi.BuildConfig

internal const val KOMGA_STARTUP_TAG = "KomgaStartup"

/** Process-relative checkpoints. Only log fixed phase names and elapsed time
 * when debug tracing was explicitly enabled. No polling or network timing. */
internal fun traceStartup(phase: String) {
    if (BuildConfig.DEBUG && Log.isLoggable(KOMGA_STARTUP_TAG, Log.DEBUG)) {
        val elapsed = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()
        Log.d(KOMGA_STARTUP_TAG, "stage=$phase elapsedMs=$elapsed")
    }
}
