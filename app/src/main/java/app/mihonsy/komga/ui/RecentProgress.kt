package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

internal fun parseKomgaReadDate(raw: String?): Long =
    runCatching { komgaReadInstant(raw).toEpochMilli() }.getOrDefault(0L)

internal fun komgaReadInstant(raw: String?): Instant {
    val value = raw?.trim()?.takeIf(String::isNotEmpty) ?: return Instant.EPOCH
    return runCatching {
        OffsetDateTime.parse(value).toInstant()
    }.recoverCatching {
        LocalDateTime.parse(value).atZone(ZoneId.systemDefault()).toInstant()
    }.getOrDefault(Instant.EPOCH)
}

internal data class RecentPosition(
    val position: Position,
    val pending: Boolean,
    val readAt: Long,
    val catalogOnly: Boolean = false,
)

internal data class ReconciledRecents<T>(val rows: List<T>, val localIds: Set<String>)

/** Pending positions may move backwards or finish a book. A cached response may also predate
 * an edit that has already been uploaded; a fresh successful server response is authoritative then. */
internal fun <T> reconcileRecents(
    remote: List<T>?,
    local: List<T>,
    positions: Map<String, RecentPosition>,
    limit: Int,
    staleSince: Long?,
    id: (T) -> String,
    readAt: (T) -> Long,
    newestFirst: Boolean = false,
    showOpeningPage: Boolean = false,
    withPage: (T, Int) -> T,
): ReconciledRecents<T> {
    val previous = remote.orEmpty().associateBy(id)
    val overrides = positions.filter { (key, state) ->
        val lastRead = previous[key]?.let(readAt)?.takeIf { it > 0 }
        remote == null || state.pending || (staleSince != null && state.readAt > (lastRead ?: staleSince))
    }
    val candidates = local.filter { remote == null || id(it) in overrides } + remote.orEmpty()
    val reconciled = candidates.distinctBy(id).mapNotNull { row ->
        val state = overrides[id(row)]?.position ?: return@mapNotNull row
        if (state.completed || state.page <= 0) null else withPage(row, state.page)
    }
    val ordered = if (newestFirst) reconciled.sortedByDescending(readAt) else reconciled
    // The server determines catalogue ordering. Resume cards still need to show
    // the local page that the reader opens before checking for a remote change.
    val rows = if (showOpeningPage) ordered.mapNotNull { row ->
        val position = positions[id(row)]?.position ?: return@mapNotNull row
        if (position.completed) null else withPage(row, position.page.coerceAtLeast(1))
    }.take(limit) else ordered.take(limit)
    return ReconciledRecents(rows, rows.map(id).filterTo(mutableSetOf()) { it in overrides })
}
