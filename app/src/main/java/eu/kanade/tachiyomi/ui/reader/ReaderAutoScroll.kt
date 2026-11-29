package eu.kanade.tachiyomi.ui.reader

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.time.Duration

/** A hidden reader or an open menu has no timer. Re-entering the page resumes immediately. */
internal suspend fun runReaderAutoScroll(
    intervals: Flow<Duration>,
    active: Flow<Boolean>,
    onPaused: () -> Unit = {},
    turn: (Duration) -> Unit,
) {
    combine(intervals, active) { interval, canTurn -> interval.takeIf { canTurn && it.isPositive() } }
        .distinctUntilChanged()
        .collectLatest { interval ->
            if (interval == null) return@collectLatest
            try {
                while (true) {
                    turn(interval)
                    delay(interval)
                }
            } finally {
                onPaused()
            }
        }
}
