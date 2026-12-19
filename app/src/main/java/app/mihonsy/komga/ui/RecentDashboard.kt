package app.mihonsy.komga.ui

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.source.KomgaSource
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException as ServerException
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import tachiyomi.domain.history.repository.ResumeChapter

/** One account's sequential dashboard refresh. A failed detail GET belongs to
 * the series, while database writes and chapter failures remain independent. */
internal class RecentSeriesDetails(private val fetch: suspend (String) -> SeriesDto) {
    private val results = mutableMapOf<String, Result<SeriesDto>>()

    suspend fun get(id: String): SeriesDto {
        currentCoroutineContext().ensureActive()
        return results.getOrPut(id) {
            try {
                Result.success(fetch(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
        }.getOrThrow()
    }
}

internal data class DashboardRecent(
    val mangaId: Long,
    val chapterId: Long,
    val title: String,
    /** Zero-based page. A zero total or timestamp denotes an unknown value. */
    val page: Int,
    val totalPages: Int,
    val readAt: Long,
    val historyId: Long = 0L,
    val coverModel: Any? = null,
    val chapterUrl: String,
    val bookSummary: BookDto? = null,
    val completed: Boolean = false,
    val openingPosition: Position? = null,
    /** One-based, only present when the live server disagrees with the page we will open. */
    val serverPage: Int? = null,
    /** The local edit that can supersede this particular server response. */
    val upload: Position? = null,
    /** Watch for a new conflict only for the edit awaiting verification at load time. */
    val checking: Position? = null,
    /** Previous catalogue hint replaced by this live request, never restored from disk. */
    val refreshedFrom: Position? = null,
)

/** A live response may replace only the exact catalogue hint in the local snapshot. */
internal fun DashboardRecent.recentOpening(
    local: RecentPosition?,
    live: DashboardRecent?,
    requestedAt: Long,
): Position? {
    if (local == null) return openingPosition
    if (local.catalogOnly && !local.pending && local.readAt <= requestedAt &&
        live != null && live.chapterUrl == chapterUrl && live.chapterId == chapterId &&
        live.refreshedFrom == local.position
    ) return live.openingPosition ?: local.position
    return local.position
}

/** A partial response can already have advanced the journal, even if the previous
 * shelf stays on screen. Re-read those hints on IO before merging another result.
 * Never carry the check across a replacement of the local history snapshot. */
internal class CheckedRecentPositions(
    private val original: Map<String, RecentPosition>,
    scope: String,
    history: List<DashboardRecent>,
    read: (String) -> BookProgress,
) {
    private val checked = original.toMutableMap().apply {
        for (row in history) {
            val id = row.chapterUrl.substringAfterLast('/')
            val old = original[id] ?: continue
            if (!old.catalogOnly || old.pending || id.isBlank() ||
                row.chapterUrl != KomgaSource.BOOK_URL_PREFIX + scope + "/" + id
            ) continue
            val current = read(row.chapterUrl)
            val opening = current.openingPosition ?: continue
            this[id] = RecentPosition(opening, current.pending != null, old.readAt, current.catalogOnly)
        }
    }

    fun forSnapshot(positions: Map<String, RecentPosition>): Map<String, RecentPosition>? =
        checked.takeIf { original === positions }
}

// A different server page may be a newer edit on another device. Only retire the
// old baseline of an overlapping upload after that exact edit is acknowledged.
internal fun DashboardRecent.visibleServerPage(current: BookProgress?): Int? {
    if (current == null) return serverPage
    if (current.conflict != null && current.pending != null && current.pending == checking) {
        return current.conflict.page.takeIf { it > 0 && it != page + 1 }
    }
    if (upload != null && current.pending == null && current.localPosition == upload && upload.page == page + 1) return null
    return serverPage
}

internal data class DashboardLayout(
    val featured: Pair<String, DashboardRecent>?,
    val groups: Map<String, List<DashboardRecent>>,
)

/** Keep the source order on ties and keep equal book IDs in different accounts independent. */
internal fun dashboardLayout(visible: Map<String, List<DashboardRecent>>): DashboardLayout {
    val featured = visible.asSequence()
        .flatMap { (source, rows) -> rows.asSequence().map { source to it } }
        .filter { (_, row) -> !row.completed && row.page >= 0 && (row.totalPages <= 0 || row.page < row.totalPages - 1) }
        .maxByOrNull { it.second.readAt }
    val groups = visible.mapValues { (source, rows) ->
        if (featured == null || source != featured.first) rows
        else rows.filterNot { it.chapterUrl == featured.second.chapterUrl }
    }
    return DashboardLayout(featured, groups)
}

internal fun visibleDashboardLimits(ids: List<String>, limitFor: (String) -> Int): Map<String, Int> =
    ids.associateWith(limitFor).filterValues { it > 0 }

// Each visible account can have a pending request. Evicting one cancels its only loader.
internal fun recentCacheCapacity(accountCount: Int): Int = maxOf(16, accountCount)

/** Do not skip a finished or unavailable last book to open an older one. */
internal fun ResumeChapter.resumePage(visible: Boolean, position: Position? = null): Int? {
    if (!visible || read || chapterUrl.isBlank() || chapterId <= 0 || mangaId <= 0 || lastPageRead < 0 ||
        position?.completed == true || totalPages < 0
    ) return null
    val page = position?.page?.toLong()?.minus(1) ?: lastPageRead
    if (page !in 0L until Int.MAX_VALUE.toLong() || (totalPages > 0 && page >= totalPages - 1)) return null
    return page.toInt()
}

/** A disk row is only a hint. Apply the same precedence as a manual open even
 * before the history query finishes. A later server result is reconciled separately. */
internal fun DashboardRecent.restoreInProgress(
    progress: BookProgress,
    chapterRead: Boolean,
    lastPageRead: Long,
): DashboardRecent? {
    val opening = progress.openingPosition
    if (opening != null) {
        if (opening.completed || opening.page <= 0) return null
        return copy(page = opening.page - 1, openingPosition = opening)
    }
    if (chapterRead) return null
    return if (lastPageRead in 1L until Int.MAX_VALUE.toLong()) copy(page = lastPageRead.toInt()) else this
}

internal fun DashboardRecent.atOpeningPosition(position: Position?, remotePage: Int?): DashboardRecent {
    val target = komgaOpeningPage(position, fromStart = false, cachedPage = page, totalPages = totalPages) ?: 0
    return copy(
        page = target,
        completed = position?.completed ?: completed,
        serverPage = remotePage?.takeIf { it > 0 && it != target + 1 },
    )
}

internal fun shelfFailureMessage(error: Throwable): Int = when {
    error is KomgaAuthException || (error is ServerException && error.statusCode in listOf(401, 403)) ->
        R.string.dashboard_connection_invalid
    error is SecurityException -> R.string.dashboard_access_lost
    error is java.io.IOException || (error is ServerException && (error.statusCode ?: 0) >= 500) ->
        R.string.dashboard_server_unavailable
    else -> R.string.dashboard_remote_error
}

internal fun useHeaderRetry(failure: Int?, hasContent: Boolean): Boolean =
    hasContent && failure == R.string.dashboard_server_unavailable

/** The index and the actual file must agree. Run on IO, since SAF may involve IPC. */
internal fun offlineStatus(store: KomgaDownloadStore, id: String): Int = when {
    store.getPath(id).isNullOrBlank() -> R.string.dashboard_not_downloaded
    store.isDownloaded(id) -> R.string.dashboard_downloaded
    else -> R.string.dashboard_file_unavailable
}

/** Each Home belongs to a single Komga connection. Never fold auth errors into a retry. */
internal fun combineHomeRetries(visibleFailures: Collection<Int>): Boolean =
    visibleFailures.count { it == R.string.dashboard_server_unavailable } >= 2
