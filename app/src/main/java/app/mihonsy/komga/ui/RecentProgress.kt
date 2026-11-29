package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position

internal data class RecentPosition(val position: Position, val pending: Boolean, val readAt: Long)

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
    remoteReadAt: (T) -> Long,
    withPage: (T, Int) -> T,
): ReconciledRecents<T> {
    val previous = remote.orEmpty().associateBy(id)
    val overrides = positions.filter { (key, state) ->
        val lastRead = previous[key]?.let(remoteReadAt)?.takeIf { it > 0 }
        remote == null || state.pending || (staleSince != null && state.readAt > (lastRead ?: staleSince))
    }
    val candidates = local.filter { remote == null || id(it) in overrides } + remote.orEmpty()
    val rows = candidates.distinctBy(id).mapNotNull { row ->
        val state = overrides[id(row)]?.position ?: return@mapNotNull row
        if (state.completed || state.page <= 0) null else withPage(row, state.page)
    }.take(limit)
    return ReconciledRecents(rows, rows.map(id).filterTo(mutableSetOf()) { it in overrides })
}
