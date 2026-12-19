package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException as ServerException
import eu.kanade.tachiyomi.R
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import tachiyomi.domain.history.repository.ResumeChapter

class RecentDashboardTest {
    private fun row(id: String, time: Long, page: Int = 0, total: Int = 4) =
        DashboardRecent(1L, 2L, id, page, total, time, chapterUrl = id)

    @Test fun failedSeriesIsFetchedOncePerRefreshAndRetryCanRecover() = runTest {
        val requests = mutableListOf<String>()
        val unavailable = ServerException("unavailable", 503)
        var offline = true
        fun refresh() = RecentSeriesDetails { id ->
            requests += id
            if (id == "2" && offline) throw unavailable
            SeriesDto(id, "Series $id")
        }
        val first = refresh()
        repeat(3) {
            assertSame(unavailable, runCatching { first.get("2") }.exceptionOrNull())
        }
        assertEquals("1", first.get("1").id)
        assertEquals(listOf("2", "1"), requests)

        offline = false
        val retry = refresh()
        repeat(3) { assertEquals("2", retry.get("2").id) }
        assertEquals(listOf("2", "1", "2"), requests)
        val anotherAccount = RecentSeriesDetails { id -> SeriesDto(id, "Other account") }
        assertEquals("Other account", anotherAccount.get("2").name)
    }

    @Test fun cancelledFetchIsNotCachedAndOneChapterFailureDoesNotPoisonItsSeries() = runTest {
        var requests = 0
        val cancelled = CancellationException("left dashboard")
        val details = RecentSeriesDetails { id ->
            if (++requests == 1) throw cancelled
            SeriesDto(id, "Series")
        }
        assertSame(cancelled, runCatching { details.get("2") }.exceptionOrNull())
        val badChapter = IllegalStateException("chapter unavailable")
        suspend fun resolve(volume: Int): String {
            val series = details.get("2")
            if (volume == 1) throw badChapter
            return series.name
        }
        assertSame(badChapter, runCatching { resolve(1) }.exceptionOrNull())
        assertEquals("Series", resolve(2))
        assertEquals(2, requests)
    }

    @Test fun allSeventeenAccountsCanLoadRecentsWithoutEvictingTheFirstRequest() = runTest {
        val accounts = (1..17).toList()
        val cache = TabDataCache<Int, Int>(this, recentCacheCapacity(accounts.size))
        val release = CompletableDeferred<Unit>()
        val requests = accounts.map { account ->
            async(start = CoroutineStart.UNDISPATCHED) {
                cache.load(account, 1) {
                    release.await()
                    account
                }
            }
        }
        release.complete(Unit)
        assertEquals(accounts, requests.awaitAll())
        assertEquals(accounts, accounts.map { cache.current(it, 1) })
        assertEquals(16, recentCacheCapacity(0))
    }

    @Test fun onlyTheConfirmedReplacementOfTheSameLocalHintChangesTheOpeningPage() {
        val history = row("komga://book/a/7", 10, page = 2, total = 12)
        val old = RecentPosition(Position(3), pending = false, readAt = 10, catalogOnly = true)
        val live = history.copy(page = 5, openingPosition = Position(6), refreshedFrom = old.position)
        val opening = history.recentOpening(old, live, requestedAt = 15)
        assertEquals(Position(6), opening)
        assertNull(live.atOpeningPosition(opening, remotePage = 6).serverPage)
        for (local in listOf(
            old.copy(pending = true), old.copy(catalogOnly = false), old.copy(readAt = 16),
            old.copy(position = Position()), old.copy(position = Position(8)),
        )) {
            assertEquals(local.position, history.recentOpening(local, live, requestedAt = 15))
        }
        for (unconfirmed in listOf(
            null, live.copy(refreshedFrom = null), live.copy(chapterId = 3),
            live.copy(chapterUrl = "komga://book/b/7"),
        )) {
            assertEquals(old.position, history.recentOpening(old, unconfirmed, requestedAt = 15))
        }
        assertEquals(Position(6), live.recentOpening(null, live, requestedAt = 15))
    }

    @Test fun recheckingHintsSkipsOtherAccountsLegacyRowsLocalHistoryAndPendingEdits() {
        val hint = RecentPosition(Position(3), pending = false, readAt = 10, catalogOnly = true)
        val original = mapOf(
            "1" to hint, "2" to hint, "3" to hint.copy(catalogOnly = false),
            "4" to hint.copy(pending = true), "5" to hint, "6" to hint,
        )
        val history = listOf("a/1", "2", "b/3", "b/4", "b/5", "b/6").map { row("komga://book/$it", 10) }
        val checked = CheckedRecentPositions(original, "b", history) { url ->
            when (url) {
                "komga://book/b/5" -> BookProgress(baseline = Position(), catalogOnly = true)
                "komga://book/b/6" -> BookProgress(baseline = Position(11))
                else -> error("Read an ineligible row")
            }
        }
        val current = requireNotNull(checked.forSnapshot(original))
        for (id in listOf("1", "2", "3", "4")) assertEquals(original[id], current[id])
        assertEquals(hint.copy(position = Position()), current["5"])
        assertEquals(hint.copy(position = Position(11), catalogOnly = false), current["6"])
        assertNull(checked.forSnapshot(original.toMap()))
    }

    @Test fun aManualUnreadOrCompletedMarkSuppressesStaleDiskProgressBeforeHistoryArrives() {
        val stale = row("book", 10, page = 5, total = 12)
        for (position in listOf(Position(), Position(12, completed = true))) {
            val mark = BookProgress(baseline = position, catalogOnly = true)
            assertNull(stale.restoreInProgress(mark, chapterRead = false, lastPageRead = 3L))
        }
        assertNull(stale.restoreInProgress(BookProgress(), chapterRead = true, lastPageRead = 5L))
    }

    @Test fun diskProgressUsesTheOpeningPositionWithoutDiscardingOfflineFallbacks() {
        val stale = row("book", 10, page = 5, total = 12)
        val catalogue = BookProgress(baseline = Position(4), catalogOnly = true)
        val pending = catalogue.copy(pending = Position(9))
        assertEquals(3, stale.restoreInProgress(catalogue, false, 6L)?.page)
        assertEquals(8, stale.restoreInProgress(pending, true, 6L)?.page)
        assertEquals(Position(9), stale.restoreInProgress(pending, true, 6L)?.openingPosition)
        assertEquals(6, stale.restoreInProgress(BookProgress(), false, 6L)?.page)
        assertEquals(stale, stale.restoreInProgress(BookProgress(), false, 0L))
        assertEquals(stale, stale.restoreInProgress(BookProgress(baseline = Position()), false, 0L))
    }

    @Test fun newestUnfinishedBookIsOnlyRemovedFromItsOwnGroup() {
        val older = row("book-1", 10)
        val current = row("book-1", 15)
        val complete = row("book-2", 20, page = 3)
        val layout = dashboardLayout(mapOf("a" to listOf(older), "b" to listOf(complete, current)))

        assertEquals("b" to current, layout.featured)
        assertEquals(listOf(older), layout.groups["a"])
        assertEquals(listOf(complete), layout.groups["b"])
    }

    @Test fun tiesRespectSourceOrderAndUnknownTotalCanResume() {
        val first = row("first", 20, page = 2, total = 0)
        val layout = dashboardLayout(mapOf("a" to listOf(first), "b" to listOf(row("second", 20))))

        assertEquals("a" to first, layout.featured)
        assertEquals(emptyList<DashboardRecent>(), layout.groups["a"])
    }

    @Test fun emptyOrFinishedHistoryNeedsNoFeaturedCard() {
        assertNull(dashboardLayout(emptyMap()).featured)
        assertNull(dashboardLayout(mapOf("a" to listOf(row("book", 10, page = 3)))).featured)
    }

    @Test fun zeroLimitRemovesSourceAndRestoringItRestoresTheNewestBook() {
        val sources = mapOf("a" to listOf(row("a", 10)), "b" to listOf(row("b", 20)))
        val chosen = listOf(3, 0, 3).map { count ->
            val limits = visibleDashboardLimits(sources.keys.toList()) { if (it == "b") count else 3 }
            dashboardLayout(sources.filterKeys { it in limits }).featured?.first
        }
        assertEquals(listOf("b", "a", "b"), chosen)
    }

    @Test fun autoResumeRejectsHiddenCompletedInvalidAndOutOfRangeWithoutFallingBackToAnotherBook() {
        val last = ResumeChapter(1, 2, "komga://book/account/id", "Vol 1", "Series", 2, false, 10)
        assertEquals(2, last.resumePage(visible = true))
        assertNull(last.resumePage(visible = false))
        assertNull(last.copy(read = true).resumePage(true))
        assertNull(last.copy(lastPageRead = -1).resumePage(true))
        assertNull(last.copy(lastPageRead = 9).resumePage(true))
        assertNull(last.copy(chapterUrl = "").resumePage(true))
        assertNull(last.resumePage(true, Position(10, true)))
        assertNull(last.resumePage(true, Position(15)))
        assertEquals(4, last.resumePage(true, Position(5)))
    }

    @Test fun recentUsesTheOpeningPositionAndMarksOnlyKnownServerDifferences() {
        val current = row("id", 123, 7, 12)
        val local = current.atOpeningPosition(Position(3), remotePage = 8)
        assertEquals(2, local.page)
        assertEquals(8, local.serverPage)
        assertNull(current.atOpeningPosition(Position(8), remotePage = 8).serverPage)
        assertNull(current.atOpeningPosition(Position(3), remotePage = null).serverPage)
        assertNull(dashboardLayout(mapOf("a" to listOf(current.copy(completed = true)))).featured)
    }

    @Test fun onlyTheConfirmedUploadRemovesItsOldServerPage() {
        val local = Position(8)
        val pending = BookProgress(baseline = Position(6), pending = local)
        val displayed = row("book", 1, 5, 64).copy(upload = local, checking = local)
            .atOpeningPosition(local, remotePage = 6)
        assertEquals(6, displayed.visibleServerPage(null))
        assertEquals(6, displayed.visibleServerPage(pending))
        assertEquals(6, displayed.visibleServerPage(pending.copy(sending = local)))
        assertEquals(6, displayed.visibleServerPage(BookProgress(baseline = Position(9))))
        assertEquals(6, displayed.visibleServerPage(BookProgress(baseline = local, catalogOnly = true)))
        assertEquals(28, displayed.visibleServerPage(pending.copy(conflict = Position(28))))
        assertNull(displayed.visibleServerPage(BookProgress(baseline = local)))
        assertEquals(7, displayed.page)
    }

    @Test fun aNewServerDifferenceSurvivesAnEarlierAcknowledgement() {
        val local = Position(8)
        val done = BookProgress(baseline = local)
        val pending = BookProgress(baseline = Position(6), pending = local)
        for (snapshot in listOf(done, pending)) {
            val displayed = row("book", 1, 27, 64).copy(checking = snapshot.pending)
                .atOpeningPosition(local, remotePage = 28)
            assertEquals(28, displayed.visibleServerPage(done))
        }
        // Another device can deliberately return the book to the old page as well.
        val reread = row("book", 2, 5, 64)
            .atOpeningPosition(local, remotePage = 6)
        assertEquals(6, reread.visibleServerPage(done))
    }

    @Test fun newConflictSupersedesTheOldPageOnlyForTheEditStillBeingChecked() {
        val local = Position(8)
        val conflict = BookProgress(baseline = Position(6), pending = local, conflict = Position(29))
        val row = row("book", 1, 27, 64).atOpeningPosition(local, remotePage = 28)
        assertEquals(29, row.copy(checking = local).visibleServerPage(conflict))
        assertEquals(28, row.copy(checking = Position(10)).visibleServerPage(conflict))
        assertEquals(28, row.visibleServerPage(conflict))
    }

    @Test fun sameBookIdsRequireIndependentDownloadChecksAndARealFile() {
        val first = mockk<KomgaDownloadStore>()
        val second = mockk<KomgaDownloadStore>()
        every { first.getPath("42") } returns "saved.cbz"
        every { first.isDownloaded("42") } returns true andThen false
        every { second.getPath("42") } returns null
        assertEquals(R.string.dashboard_downloaded, offlineStatus(first, "42"))
        assertEquals(R.string.dashboard_not_downloaded, offlineStatus(second, "42"))
        assertEquals(R.string.dashboard_file_unavailable, offlineStatus(first, "42"))
    }

    @Test fun loadingFailuresExposeActionsWithoutServerMessages() {
        assertEquals(R.string.dashboard_connection_invalid, shelfFailureMessage(KomgaAuthException("expired")))
        assertEquals(R.string.dashboard_server_unavailable, shelfFailureMessage(ServerException("down", 503)))
        assertEquals(R.string.dashboard_access_lost, shelfFailureMessage(SecurityException()))
        assertEquals(R.string.dashboard_remote_error, shelfFailureMessage(IllegalArgumentException()))
    }

    @Test fun onlyTemporaryFailuresWithContentUseHeaderRetry() {
        val unavailable = shelfFailureMessage(ServerException("down", 503))
        assertEquals(true, useHeaderRetry(unavailable, hasContent = true))
        assertEquals(false, useHeaderRetry(unavailable, hasContent = false))
        for (failure in listOf(null, R.string.dashboard_connection_invalid, R.string.dashboard_access_lost,
            R.string.dashboard_local_error, R.string.dashboard_remote_error)) {
            assertEquals(false, useHeaderRetry(failure, hasContent = true))
        }
    }

    @Test fun editingKomgaConnectionKeepsProxyPrefixAndPort() {
        val url = "https://example.test:8443/books/my%20komga"
        val parsed = parseHttpUrl(url)
        assertEquals(url, komgaBaseUrl(parsed.scheme, parsed.host, parsed.port, parsed.path))
        assertEquals("https://example.test/komga", komgaBaseUrl("https", "example.test", "", " komga/ "))
        assertEquals("http://example.test", komgaBaseUrl("http", "example.test", "", "/"))
    }
}
