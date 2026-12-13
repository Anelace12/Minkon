package eu.kanade.tachiyomi.ui.reader

import tachiyomi.domain.history.model.HistoryUpdate
import java.util.Date

/** Main-thread snapshots. Loading a chapter does not establish that the reader saw it. */
internal class DisplayedChapterHistory {
    private var displayed: Long? = null
    private var started: Long? = null

    fun resume(now: Long) {
        if (displayed != null && started == null) started = now
    }

    fun displayed(id: Long, now: Long): HistoryUpdate? {
        if (displayed == id) return null
        val previous = pause(now)
        displayed = id
        started = now
        return previous
    }

    fun pause(now: Long): HistoryUpdate? {
        val start = started ?: return null
        started = null
        return HistoryUpdate(requireNotNull(displayed), Date(), (now - start).coerceAtLeast(0L))
    }
}
