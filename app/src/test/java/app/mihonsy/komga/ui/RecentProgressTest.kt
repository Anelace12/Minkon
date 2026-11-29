package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecentProgressTest {
    private data class Row(val id: String, val page: Int, val readAt: Long = 10)
    private val remote = listOf(Row("rewound", 6), Row("finished", 2), Row("other", 3))
    private val local = listOf(Row("finished", 10, 50), Row("rewound", 2, 45), Row("new", 1, 40))

    private fun merge(pending: Boolean, staleSince: Long?) = reconcileRecents(
        remote, local,
        mapOf(
            "rewound" to RecentPosition(Position(2), pending, 45),
            "finished" to RecentPosition(Position(10, true), pending, 50),
            "new" to RecentPosition(Position(1), pending, 40),
        ),
        limit = 5, staleSince = staleSince, id = Row::id, remoteReadAt = Row::readAt,
    ) { row, page -> row.copy(page = page) }

    @Test fun pendingWinsAgainstLiveServerEvenForRewindAndCompletion() {
        assertEquals(listOf("rewound" to 2, "new" to 1, "other" to 3), merge(true, null).rows.map { it.id to it.page })
        assertEquals(setOf("rewound", "new"), merge(true, null).localIds)
    }

    @Test fun alreadyUploadedChangesOverrideOldCacheButDoNotOverrideFreshServer() {
        assertEquals(listOf("rewound" to 2, "new" to 1, "other" to 3), merge(false, 20).rows.map { it.id to it.page })
        assertEquals(remote, merge(false, null).rows)
    }
}
