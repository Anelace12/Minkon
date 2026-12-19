package app.mihonsy.komga.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

internal const val SHELF_REFRESH_MS = 10 * 60_000L

// Across process starts only the wall clock survives. A clock rollback must not
// make an old snapshot authoritative. The usual in-process timer stays monotonic.
internal fun isShelfSnapshotFresh(checkedAt: Long, now: Long = System.currentTimeMillis()): Boolean =
    checkedAt > 0 && checkedAt <= now && now - checkedAt < SHELF_REFRESH_MS

/** All times use SystemClock.elapsedRealtime so changes to the wall clock do not force refreshes. */
internal class TabRefreshPolicy<K>(private val createdAt: Long, private val interval: Long = SHELF_REFRESH_MS) {
    private val attempts = mutableMapOf<K, Long>()

    fun remaining(key: K, now: Long) = (interval - (now - (attempts[key] ?: createdAt))).coerceAtLeast(0L)

    fun attempted(key: K, now: Long) {
        attempts[key] = now
    }
}

/** A reader/detail visit can change displayed local or remote data while the main activity is paused. */
internal object CatalogueVisits {
    var generation = 0
        private set
    fun note() { generation++ }
}

/** Bound the age of a reused detail snapshot even after many brief interruptions.
 * CatalogueVisits also counts this detail activity's own pause, so mark child launches explicitly. */
internal class ShelfResumePolicy(createdAt: Long) {
    private var checkedAt = createdAt
    private var visitedChild = false

    fun childOpened() { visitedChild = true }

    fun shouldRefresh(now: Long, force: Boolean = false): Boolean {
        if (!force && !visitedChild && now - checkedAt < 30_000L) return false
        visitedChild = false
        checkedAt = now
        return true
    }
}

@Composable
internal fun rememberShelfResumePolicy(
    shelf: Any,
    force: () -> Boolean = { false },
    onResume: (refresh: Boolean) -> Unit,
): ShelfResumePolicy {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val policy = remember(lifecycle, shelf) { ShelfResumePolicy(SystemClock.elapsedRealtime()) }
    val resumed by rememberUpdatedState { onResume(policy.shouldRefresh(SystemClock.elapsedRealtime(), force())) }
    DisposableEffect(lifecycle, policy) {
        var paused = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) paused = true
            if (event == Lifecycle.Event.ON_RESUME && paused) {
                paused = false
                resumed()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return policy
}
