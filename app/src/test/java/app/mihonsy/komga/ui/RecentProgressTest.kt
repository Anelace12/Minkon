package app.mihonsy.komga.ui

import app.mihonsy.komga.data.sync.Position
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RecentProgressTest {
    private data class Row(val id: String, val page: Int, val readAt: Long = 10)
    private val remote = listOf(Row("rewound", 6), Row("finished", 2), Row("other", 3))
    private val local = listOf(Row("finished", 10, 50), Row("rewound", 2, 45), Row("new", 1, 40))

    @Test fun homeKeepsServerOrderingButUsesThePageThatWillOpen() {
        val result = reconcileRecents(
            remote, local, mapOf("rewound" to RecentPosition(Position(2), pending = false, readAt = 45)),
            limit = 5, staleSince = null, id = Row::id, readAt = Row::readAt, showOpeningPage = true,
        ) { row, page -> row.copy(page = page) }
        assertEquals(remote.map { it.id }, result.rows.map { it.id })
        assertEquals(2, result.rows.first().page)
    }

    @Test fun readDateHonorsUtcAndExplicitOffsets() {
        val expected = Instant.parse("2026-11-30T16:12:00.123Z").toEpochMilli()

        assertEquals(expected, parseKomgaReadDate("2026-11-30T16:12:00.123456789Z"))
        assertEquals(expected, parseKomgaReadDate("2026-12-01T00:12:00.123456789+08:00"))
        assertEquals(0L, parseKomgaReadDate(null))
    }

    @Test fun readDateWithoutAnOffsetUsesTheDeviceTimeZone() {
        val date = LocalDateTime.of(2026, 12, 1, 0, 12)

        assertEquals(date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), parseKomgaReadDate("2026-12-01T00:12:00"))
    }

    private fun merge(pending: Boolean, staleSince: Long?) = reconcileRecents(
        remote, local,
        mapOf(
            "rewound" to RecentPosition(Position(2), pending, 45),
            "finished" to RecentPosition(Position(10, true), pending, 50),
            "new" to RecentPosition(Position(1), pending, 40),
        ),
        limit = 5, staleSince = staleSince, id = Row::id, readAt = Row::readAt,
    ) { row, page -> row.copy(page = page) }

    @Test fun pendingWinsAgainstLiveServerEvenForRewindAndCompletion() {
        assertEquals(listOf("rewound" to 2, "new" to 1, "other" to 3), merge(true, null).rows.map { it.id to it.page })
        assertEquals(setOf("rewound", "new"), merge(true, null).localIds)
    }

    @Test fun alreadyUploadedChangesOverrideOldCacheButDoNotOverrideFreshServer() {
        assertEquals(listOf("rewound" to 2, "new" to 1, "other" to 3), merge(false, 20).rows.map { it.id to it.page })
        assertEquals(remote, merge(false, null).rows)
    }

    @Test fun pendingRevisitOfPreviousVolumeAppearsAheadOfServerProgress() {
        val laterVolume = Row("vol26", 170)
        val previousVolume = Row("vol25", 1, 20)
        val result = reconcileRecents(
            listOf(laterVolume), listOf(previousVolume),
            mapOf(previousVolume.id to RecentPosition(Position(1), pending = true, readAt = 20)),
            limit = 2, staleSince = null, id = Row::id, readAt = Row::readAt,
        ) { row, page -> row.copy(page = page) }

        assertEquals(listOf(previousVolume, laterVolume), result.rows)
    }

    @Test fun recentSortsByTimeAfterMergingPendingProgressAndBeforeApplyingLimit() {
        val olderLocal = Row("older", 10, 25)
        val newerServer = Row("newer", 3, 47)
        val pending = mapOf(olderLocal.id to RecentPosition(Position(12), pending = true, readAt = olderLocal.readAt))

        fun recent(limit: Int) = reconcileRecents(
            remote = listOf(newerServer, olderLocal.copy(page = 9, readAt = 50)),
            local = listOf(olderLocal), positions = pending, limit = limit, staleSince = null,
            id = Row::id, readAt = Row::readAt, newestFirst = true,
        ) { row, page -> row.copy(page = page) }.rows

        assertEquals(listOf(newerServer, olderLocal.copy(page = 12)), recent(2))
        assertEquals(listOf(newerServer), recent(1))
    }
}
