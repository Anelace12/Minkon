package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.work.ListenableWorker.Result as WorkResult
import app.mihonsy.komga.data.seriesMarkTargets
import app.mihonsy.komga.data.KOMGA_READER_SORT
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.ReadProgressDto
import app.mihonsy.komga.ui.CheckedRecentPositions
import app.mihonsy.komga.ui.DashboardRecent
import app.mihonsy.komga.ui.RecentPosition
import app.mihonsy.komga.ui.recentOpening
import eu.kanade.tachiyomi.ui.reader.unopenedDirectoryPosition
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class KomgaProgressDeliveryTest {
    private val key = "komga://book/b/7"
    private val series = "komga://series/b/1"
    private val sixthPage = BookDto("7", "book", seriesId = "1", readProgress = ReadProgressDto(page = 6))
    private fun directoryClient(): KomgaApiClient = mockk {
        every { bookUrl(any()) } answers { "komga://book/b/" + firstArg<String>() }
        every { seriesUrl(any()) } answers { "komga://series/b/" + firstArg<String>() }
    }

    @Test
    fun freshRecentGetCanReplaceOnlyAnExistingHintInItsOwnAccount() = runTest {
        val journal = ProgressJournal(journalContext())
        val other = "komga://book/a/7"
        val legacy = "komga://book/b/8"
        journal.seedAll(mapOf(key to Position(2), other to Position(3)))
        journal.withCatalogueRead("komga://book/b/") { request ->
            for (id in listOf(legacy, other)) {
                assertNull(journal.recentSnapshot(id, request, 6, refreshHint = true).refreshedFrom)
            }
            assertNull(journal.recentSnapshot(key, request, 0, refreshHint = true).refreshedFrom)
            assertNull(journal.recentSnapshot(key, request, 6).refreshedFrom)
            val refreshed = journal.recentSnapshot(key, request, 6, refreshHint = true)
            assertEquals(Position(2), refreshed.refreshedFrom)
            assertEquals(Position(6), refreshed.opening)
        }
        assertEquals(BookProgress(), journal.read(legacy))
        assertEquals(Position(3), journal.read(other).openingPosition)
        assertEquals(BookProgress(baseline = Position(6), catalogOnly = true), journal.read(key))
    }

    @Test
    fun repeatedRecentRetriesFollowTheJournalEvenWhenAnotherSeriesFailed() = runTest {
        val journal = ProgressJournal(journalContext())
        val prefix = "komga://book/b/"
        val local = DashboardRecent(1, 2, "book", 2, 32, 10, chapterUrl = key)
        val positions = mapOf("7" to RecentPosition(Position(3), pending = false, readAt = 10, catalogOnly = true))
        journal.seedAll(mapOf(key to Position(3)))
        fun checkPositions() = CheckedRecentPositions(positions, "b", listOf(local), journal::read)
        journal.withCatalogueRead(prefix) { delayed ->
            // A's hint was committed even when B failed, so a retry can report 6 -> 6.
            for (page in listOf(6, 6, 9, 9)) {
                journal.withCatalogueRead(prefix) { request ->
                    val accepted = journal.recentSnapshot(key, request, page, refreshHint = true)
                    val checked = checkPositions()
                    val current = requireNotNull(checked.forSnapshot(positions)).getValue("7")
                    assertEquals(Position(page), local.recentOpening(current, null, 20))
                    assertEquals(accepted.opening, current.position)
                    assertFalse(current.pending)
                    assertTrue(current.catalogOnly)
                    val newer = mapOf("7" to RecentPosition(Position(11), pending = true, readAt = 21))
                    assertNull(checked.forSnapshot(newer))
                }
            }
            assertNull(journal.recentSnapshot(key, delayed, 5, refreshHint = true).refreshedFrom)
            assertEquals(Position(9), checkPositions().forSnapshot(positions)?.get("7")?.position)
        }
        journal.withCatalogueRead(prefix) { request ->
            journal.record(key, Position(11), scheduleNow = false)
            assertNull(journal.recentSnapshot(key, request, 6, refreshHint = true).refreshedFrom)
            val current = requireNotNull(checkPositions().forSnapshot(positions)).getValue("7")
            assertEquals(Position(11), current.position)
            assertTrue(current.pending)
            assertFalse(current.catalogOnly)
        }
    }

    @Test
    fun delayedRecentGetCannotUndoManualMarkOrLaterCatalogueRead() = runTest {
        val prefix = "komga://book/b/"
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(2)))
        journal.withCatalogueRead(prefix) { delayed ->
            assertTrue(journal.mark(mapOf(key to Position())) {})
            assertNull(journal.recentSnapshot(key, delayed, 6, refreshHint = true).refreshedFrom)
            assertEquals(Position(), journal.read(key).openingPosition)
        }
        journal.withCatalogueRead(prefix) { delayed ->
            journal.withCatalogueRead(prefix) { fresh ->
                val accepted = journal.recentSnapshot(key, fresh, 7, refreshHint = true)
                assertEquals(Position(), accepted.refreshedFrom)
            }
            assertNull(journal.recentSnapshot(key, delayed, 6, refreshHint = true).refreshedFrom)
            assertEquals(Position(7), journal.read(key).openingPosition)
        }
    }

    @Test
    fun recentGetCannotReplaceARenderedPageOrPendingEdit() = runTest {
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(2)))
        journal.withCatalogueRead("komga://book/b/") { request ->
            for (page in listOf(2, 8)) {
                journal.record(key, Position(page), scheduleNow = false)
                val before = journal.read(key)
                val recent = journal.recentSnapshot(key, request, 6, refreshHint = true)
                assertNull(recent.refreshedFrom)
                assertEquals(Position(page), recent.opening)
                assertEquals(before, journal.read(key))
            }
        }
    }

    @Test
    fun recentRequestSeesOnlyItsOwnOverlappingDeliveryIncludingAConfirmedLostResponse() = runTest {
        val prefix = "komga://book/b/"
        val old = Position(6)
        val local = Position(8)
        for (confirmedByGet in listOf(false, true)) {
            val context = journalContext()
            val shelf = ProgressJournal(context)
            val worker = ProgressJournal(context)
            worker.seed(key, old)
            worker.record(key, local, scheduleNow = false)
            shelf.withCatalogueRead(prefix) { request ->
                assertEquals(local, shelf.recentSnapshot(key, request, 6).upload)
                assertNull(shelf.recentSnapshot(key, request, 28).upload)
                assertEquals(local, shelf.recentSnapshot(key, request, 28).checking)
                assertTrue(worker.beginSend(key, worker.read(key)))
                if (confirmedByGet) {
                    worker.review(key, worker.read(key), local)
                } else {
                    worker.sent(key, local)
                }
                assertNull(worker.read(key).pending)
                val (opening, delivery, checking) = shelf.recentSnapshot(key, request, 6)
                assertEquals(local, opening)
                assertEquals(local, delivery)
                assertNull(checking)
                assertNull(shelf.recentSnapshot(key, request, 28).upload)
                assertNull(shelf.recentSnapshot("komga://book/a/7", request, 6).upload)
                assertNull(shelf.recentSnapshot("komga://book/b/8", request, 6).upload)
                shelf.withCatalogueRead(prefix) { fresh ->
                    assertNull(shelf.recentSnapshot(key, fresh, 6).upload)
                }
            }
        }
    }

    @Test
    fun aTurnDuringPatchKeepsBothAcknowledgementsForTheOverlappingRecentRead() = runTest {
        val prefix = "komga://book/b/"
        for (confirmedByGet in listOf(false, true)) {
            val book = ProgressJournal(journalContext())
            book.seed(key, Position(6))
            book.record(key, Position(8), scheduleNow = false)
            book.withCatalogueRead(prefix) { first ->
                assertTrue(book.beginSend(key, book.read(key)))
                book.record(key, Position(9), scheduleNow = false)
                if (confirmedByGet) {
                    book.review(key, book.read(key), Position(8))
                } else {
                    book.sent(key, Position(8))
                }
                assertEquals(BookProgress(Position(8), Position(9)), book.read(key))
                assertEquals(Position(9), book.recentSnapshot(key, first, 6).upload)
                book.withCatalogueRead(prefix) { second ->
                    assertTrue(book.beginSend(key, book.read(key)))
                    book.sent(key, Position(9))
                    assertEquals(Position(9), book.recentSnapshot(key, first, 6).upload)
                    assertEquals(Position(9), book.recentSnapshot(key, first, 8).upload)
                    assertNull(book.recentSnapshot(key, second, 6).upload)
                    assertEquals(Position(9), book.recentSnapshot(key, second, 8).upload)
                }
            }
        }
    }

    @Test
    fun overlappingRecentRequestsRememberOnlyTheirOwnConfirmedPages() = runTest {
        val prefix = "komga://book/b/"
        val book = ProgressJournal(journalContext())
        book.seed(key, Position(6))
        fun send(page: Int) {
            book.record(key, Position(page), scheduleNow = false)
            assertTrue(book.beginSend(key, book.read(key)))
            book.sent(key, Position(page))
        }
        book.withCatalogueRead(prefix) { first ->
            send(8)
            book.withCatalogueRead(prefix) { second ->
                send(9)
                assertEquals(Position(9), book.recentSnapshot(key, first, 6).upload)
                assertEquals(Position(9), book.recentSnapshot(key, first, 8).upload)
                assertNull(book.recentSnapshot(key, second, 6).upload)
                assertEquals(Position(9), book.recentSnapshot(key, second, 8).upload)
                assertNull(book.recentSnapshot(key, first, 28).upload)
                assertTrue(book.mark(mapOf(key to Position(11))) {})
                // A menu mark is only a catalogue hint, not a confirmed reader
                // baseline. It cannot authorize hiding a server difference.
                send(13)
                assertNull(book.recentSnapshot(key, first, 6).upload)
                assertNull(book.recentSnapshot(key, second, 11).upload)
                send(14)
                assertEquals(Position(14), book.recentSnapshot(key, second, 13).upload)
            }
        }
    }

    @Test
    fun failedPatchDoesNotCancelAnAppendedUploadOfANewerRenderedPage() = runTest {
        for (delivered in listOf(true, false)) {
            val journal = ProgressJournal(journalContext())
            val client = directoryClient()
            journal.seed(key, Position(6))
            journal.record(key, Position(8), scheduleNow = false)
            val updated = sixthPage.copy(readProgress = ReadProgressDto(page = 8))
            coEvery { client.getBook("7", true) } returnsMany listOf(sixthPage, if (delivered) updated else sixthPage)
            coEvery { client.updateReadProgress("7", 8, false) } coAnswers {
                journal.record(key, Position(9), scheduleNow = false)
                if (delivered) throw IOException("lost last response")
                throw KomgaException("rejected", 400)
            }
            coEvery { client.updateReadProgress("7", 9, false) } returns Unit
            assertEquals(WorkResult.success(), syncQueuedProgress(key, journal, client, 4))
            assertEquals(Position(9), journal.read(key).pending)
            assertEquals(Position(8), journal.read(key).sending)
            assertEquals(WorkResult.success(), syncQueuedProgress(key, journal, client, 0))
            assertEquals(BookProgress(Position(9)), journal.read(key))
            coVerify(exactly = 2) { client.getBook("7", true) }
            coVerify(exactly = 1) { client.updateReadProgress("7", 9, false) }
        }
    }

    @Test
    fun aConflictEndsTheLostPatchSoAnotherDeviceCanReturnToThatPage() = runTest {
        val entries = mutableMapOf<String, String>()
        val journal = ProgressJournal(journalContext(entries))
        journal.seed(key, Position(6))
        journal.record(key, Position(8), scheduleNow = false)
        assertTrue(journal.beginSend(key, journal.read(key)))
        journal.record(key, Position(9), scheduleNow = false)
        val client = directoryClient()
        coEvery { client.getBook("7", true) } returns sixthPage.copy(readProgress = ReadProgressDto(page = 28))
        assertTrue(syncKomgaProgress(key, journal, client))
        val shown = BookProgress(Position(6), Position(9), Position(28))
        assertEquals(shown, journal.read(key))
        assertFalse(entries.containsKey("sending/$key"))
        // Also exercise both formats left behind by earlier builds.
        for (inline in listOf(false, true)) {
            if (inline) {
                entries[key] = Json.encodeToString(shown.copy(sending = Position(8)))
            } else {
                entries[key] = Json.encodeToString(shown)
                entries["sending/$key"] = Json.encodeToString(BookProgress(Position(8)))
            }
            val restored = ProgressJournal(journalContext(entries))
            assertEquals(shown, restored.read(key))
            assertFalse(entries.containsKey("sending/$key"))
            for (page in listOf(29, 8)) {
                val before = restored.read(key)
                val expected = shown.copy(conflict = Position(page))
                assertEquals(expected, restored.review(key, before, Position(page)))
                assertFalse(restored.resolve(key, before, useLocal = false))
                assertTrue(syncKomgaProgress(key, restored, client))
                assertEquals(expected, restored.read(key))
            }
        }
        coVerify(exactly = 1) { client.getBook("7", true) }
        coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
    }

    @Test
    fun aTurnDuringBackoffDoesNotSpendTheAppendedWorkersRetryBudget() = runTest {
        val context = journalContext()
        val client = directoryClient()
        val journal = ProgressJournal(context)
        journal.seed(key, Position(6))
        journal.record(key, Position(8), scheduleNow = false)
        coEvery { client.getBook("7", true) } returns sixthPage
        coEvery { client.updateReadProgress("7", 8, false) } throws IOException("offline")
        assertEquals(WorkResult.retry(), syncQueuedProgress(key, journal, client, 3) { error("not exhausted") })
        journal.record(key, Position(9), scheduleNow = false)
        // After a restart the old worker's final attempt reads page 9, not 8.
        val restored = ProgressJournal(context)
        coEvery { client.updateReadProgress("7", 9, false) } throws KomgaException("unavailable", 503)
        assertEquals(WorkResult.success(), syncQueuedProgress(key, restored, client, 4) { true })
        assertEquals(Position(9), restored.read(key).pending)
        assertEquals(Position(9), restored.read(key).sending)
        // The new GET confirms delivery even though the last response was lost.
        coEvery { client.getBook("7", true) } returns sixthPage.copy(readProgress = ReadProgressDto(page = 9))
        assertEquals(WorkResult.success(), syncQueuedProgress(key, restored, client, 0))
        assertEquals(BookProgress(Position(9)), restored.read(key))
        coVerify(exactly = 3) { client.getBook("7", true) }
        coVerify(exactly = 1) { client.updateReadProgress("7", 9, false) }
    }

    @Test
    fun sameEditKeepsBoundedWorkerRetriesAndRemainsPendingAfterFailure() = runTest {
        val journal = ProgressJournal(journalContext())
        val client = directoryClient()
        journal.seed(key, Position(6))
        journal.record(key, Position(8), scheduleNow = false)
        coEvery { client.getBook("7", true) } throws IOException("offline")
        assertEquals(WorkResult.retry(), syncQueuedProgress(key, journal, client, 0))
        assertEquals(WorkResult.failure(), syncQueuedProgress(key, journal, client, 4))
        coEvery { client.getBook("7", true) } throws KomgaException("rejected", 400)
        assertEquals(WorkResult.failure(), syncQueuedProgress(key, journal, client, 4) { error("permanent failure") })
        assertEquals(Position(8), journal.read(key).pending)
        coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
    }

    @Test
    fun firstDirectoryTapRechecksTheTargetButDoesNotClaimThePageWasRendered() = runTest {
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(3)))
        val client = directoryClient()
        coEvery { client.getBook("7", true) } returns sixthPage
        assertEquals(Position(6), journal.unopenedDirectoryPosition(key, series, false) { client })
        assertTrue(journal.read(key).catalogOnly)
        assertNull(journal.read(key).localPosition)
        journal.record(key, Position(6), scheduleNow = false)
        assertEquals(Position(6), journal.read(key).localPosition)
        assertNull(journal.read(key).pending)
        assertNull(journal.unopenedDirectoryPosition(key, series, false) { client })
        coVerify(exactly = 1) { client.getBook(any(), true) }
    }

    @Test
    fun delayedDirectoryCannotUndoANewerSingleBookCheckEvenForUnchangedAndZeroPages() = runTest {
        for (target in listOf(6, 0)) {
            val context = journalContext()
            val directory = ProgressJournal(context)
            val reader = ProgressJournal(context)
            val client = directoryClient()
            val sibling = "komga://book/b/8"
            if (target != 0) reader.seedAll(mapOf(key to Position(target)))
            val delayed = CompletableDeferred<Unit>()
            val old = async(start = CoroutineStart.UNDISPATCHED) {
                directory.withCatalogueRead("komga://book/b/") { request ->
                    delayed.await()
                    directory.seedAll(mapOf(key to Position(1), sibling to Position(7)), request)
                }
            }
            coEvery { client.getBook("7", true) } returns sixthPage.copy(
                media = MediaDto(pagesCount = 16),
                fileHash = "new-edition",
                readProgress = ReadProgressDto(page = target).takeIf { target > 0 },
            )
            var verified: BookDto? = null
            val checked = reader.unopenedDirectoryPosition(key, series, false, onVerifiedBook = { verified = it }) { client }
            assertEquals(Position(target), checked)
            assertEquals(16, verified?.media?.pagesCount)
            assertEquals("new-edition", verified?.fileHash)
            delayed.complete(Unit)
            old.await()
            assertEquals(checked, reader.read(key).openingPosition)
            assertNull(reader.read(key).localPosition)
            assertEquals(Position(7), reader.read(sibling).openingPosition)
            directory.withCatalogueRead("komga://book/b/") { request ->
                directory.seedAll(mapOf(key to Position(9)), request)
            }
            assertEquals(Position(9), reader.read(key).openingPosition)
        }
    }

    @Test
    fun failedBookCheckDoesNotInvalidateTheDirectoryAlreadyInFlight() = runTest {
        val journal = ProgressJournal(journalContext())
        val client = directoryClient()
        coEvery { client.getBook("7", true) } throws IOException("offline")
        journal.withCatalogueRead("komga://book/b/") { request ->
            assertNull(journal.unopenedDirectoryPosition(key, series, false) { client })
            journal.seedAll(mapOf(key to Position(9)), request)
        }
        assertEquals(Position(9), journal.read(key).openingPosition)
    }

    @Test
    fun delayedFirstOpenCannotUndoAManualMarkOrUseAnotherAccountsPage() = runTest {
        val journal = ProgressJournal(journalContext())
        val client = directoryClient()
        coEvery { client.getBook("7", true) } coAnswers {
            journal.mark(mapOf(key to Position())) {}
            sixthPage
        }
        assertNull(journal.unopenedDirectoryPosition(key, series, true) { client })
        assertNull(journal.unopenedDirectoryPosition("komga://book/a/7", series, false) { client })
        assertEquals(Position(), journal.unopenedDirectoryPosition(key, series, false) { client })
        assertEquals(Position(), journal.read(key).openingPosition)
        coVerify(exactly = 1) { client.getBook(any(), true) }
    }

    @Test
    fun aStaleShelfAfterMarkUnreadCannotRestoreTheOldPageWhenOffline() = runTest {
        val journal = ProgressJournal(journalContext())
        journal.seedCachedShelf(mapOf(key to Position(6)))
        assertTrue(journal.read(key).catalogOnly)
        assertEquals(Position(6), journal.read(key).openingPosition)
        journal.mark(mapOf(key to Position())) {}
        journal.seedCachedShelf(mapOf(key to Position(6)))
        assertEquals(Position(), journal.read(key).openingPosition)
        assertNull(journal.read(key).localPosition)
        journal.withCatalogueRead("komga://book/b/") { request ->
            journal.seedAll(mapOf(key to Position(18)), request)
        }
        journal.seedCachedShelf(mapOf(key to Position(6)))
        assertEquals(Position(18), journal.read(key).openingPosition)
    }

    @Test
    fun unopenedShelfCanResetAnOldCatalogueHintButNotARealFirstPage() = runTest {
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(64, completed = true)))
        val client = directoryClient()
        coEvery { client.getBook("7", true) } returns sixthPage.copy(readProgress = null)
        assertEquals(Position(), journal.unopenedDirectoryPosition(key, series, true) { client })
        assertNull(journal.read(key).localPosition)
        journal.record(key, Position(1), scheduleNow = false)
        assertNull(journal.unopenedDirectoryPosition(key, series, false) { error("Opened book rechecked") })
        assertEquals(Position(1), journal.read(key).localPosition)
    }

    @Test
    fun aLocalPageRecordedDuringTheFirstShelfRequestWins() = runTest {
        val journal = ProgressJournal(journalContext())
        val client = directoryClient()
        coEvery { client.getBook("7", true) } coAnswers {
            journal.record(key, Position(12), scheduleNow = false)
            sixthPage
        }
        assertEquals(Position(12), journal.unopenedDirectoryPosition(key, series, false) { client })
        assertEquals(Position(12), journal.read(key).pending)
        assertNull(journal.read(key).baseline)
    }

    @Test
    fun slowOrMismatchedDirectoryCheckLeavesTheKnownPageAvailable() = runTest {
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(2)))
        val client = directoryClient()
        coEvery { client.getBook("7", true) } returns sixthPage.copy(seriesId = "other")
        assertNull(journal.unopenedDirectoryPosition(key, series, false) { client })
        coEvery { client.getBook("7", true) } coAnswers { awaitCancellation() }
        assertNull(journal.unopenedDirectoryPosition(key, series, false) { client })
        assertEquals(Position(2), journal.read(key).openingPosition)
        assertNull(journal.read(key).localPosition)
    }

    @Test
    fun stoppingWhileQueuedForAnEarlierManualMarkCannotStartAnotherWrite() = runTest {
        val journal = ProgressJournal(journalContext())
        val release = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            journal.markOutcome(mapOf(key to Position(6))) { release.await() }
        }
        var stopped = false
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            journal.markOutcome(mapOf(key to Position()), stop = { stopped }) { error("must not send") }
        }
        assertFalse(queued.isCompleted)
        stopped = true
        release.complete(Unit)
        assertEquals(MarkOutcome.Applied, first.await())
        assertEquals(MarkOutcome.Stopped, queued.await())
        assertEquals(Position(6), journal.read(key).baseline)
    }

    @Test
    fun liveSeriesMembershipProtectsMovedBooksAndMigratedPendingRows() = runTest {
        val entries = mutableMapOf<String, String>()
        val journal = ProgressJournal(journalContext(entries))
        val client = directoryClient()
        val moved = client.bookUrl("8")
        val unopened = client.bookUrl("9")
        val current = sixthPage.copy(media = MediaDto(pagesCount = 64))
        coEvery { client.getSeriesBooks("1", 0, 200, null, KOMGA_READER_SORT) } returns PageableDto(
            content = listOf(current, current.copy(id = "8", deleted = true), current.copy(id = "9")),
            totalElements = 3, totalPages = 1,
        )
        val targets = client.seriesMarkTargets("1", completed = true)
        assertEquals(mapOf(key to Position(64, true), unopened to Position(64, true)), targets)
        journal.seed(moved, Position(13))
        journal.seed(key, Position(6))
        assertEquals(MarkOutcome.Applied, journal.markOutcome(targets, existingOnly = true) {})
        assertEquals(Position(64, true), journal.read(key).baseline)
        assertEquals(Position(13), journal.read(moved).baseline)
        assertFalse(entries.containsKey(unopened))
        // A scoped journal under a legacy parent still blocks the command.
        journal.record(unopened, Position(14), scheduleNow = false)
        val unread = client.seriesMarkTargets("1", completed = false)
        assertEquals(MarkOutcome.Blocked, journal.markOutcome(unread, existingOnly = true) { error("must not send") })
        assertEquals(Position(14), journal.read(unopened).pending)
        assertEquals(Position(64, true), journal.read(key).baseline)
    }

    private fun journalContext(entries: MutableMap<String, String> = mutableMapOf()): Context {
        val context = mockk<Context>()
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>()
        every { context.getSharedPreferences("komga_progress_v1", Context.MODE_PRIVATE) } returns prefs
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), null) } answers { entries[firstArg<String>()] }
        every { prefs.contains(any()) } answers { entries.containsKey(firstArg<String>()) }
        every { editor.putString(any(), any()) } answers {
            entries[firstArg<String>()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            entries.remove(firstArg<String>())
            editor
        }
        every { editor.apply() } returns Unit
        return context
    }

    @Test
    fun bookAndSeriesMarksOnlyReplaceAcknowledgedEntriesOfThisAccountAfterSuccess() = runTest {
        val book = "komga://book/test/1"
        val other = "komga://book/another/1"
        val next = "komga://book/test/2"
        val journal = ProgressJournal(journalContext())
        journal.seed(book, Position(13))
        journal.seed(other, Position(7))
        val targets = mapOf(book to Position(), next to Position())
        val failure = runCatching { journal.mark(targets) { throw IOException("offline") } }
        assertTrue(failure.exceptionOrNull() is IOException)
        assertEquals(Position(13), journal.read(book).localPosition)
        assertTrue(journal.mark(targets) { })
        assertEquals(null, journal.read(book).localPosition)
        assertEquals(Position(), journal.read(book).openingPosition)
        assertEquals(Position(7), journal.read(other).localPosition)
        val done = Position(64, true)
        assertTrue(journal.mark(mapOf(book to done)) { })
        assertEquals(done, journal.read(book).openingPosition)
        journal.seedAll(mapOf(book to Position(5)))
        assertEquals(Position(5), journal.read(book).openingPosition)
    }

    @Test
    fun delayedDirectoryCannotUndoManualMarksEvenForNewOrUnchangedRows() = runTest {
        val context = journalContext()
        val reader = ProgressJournal(context)
        val menu = ProgressJournal(context)
        val prefix = "komga://book/directory-test/"
        val old = prefix + "old"
        val new = prefix + "new"
        val same = prefix + "same"
        val untouched = prefix + "untouched"
        val rendered = prefix + "rendered"
        val done = Position(64, true)
        reader.seedAll(mapOf(old to Position(5), same to done))
        reader.seed(rendered, Position(7))
        val release = CompletableDeferred<Unit>()
        val delayed = async(start = CoroutineStart.UNDISPATCHED) {
            reader.withCatalogueRead(prefix) { request ->
                release.await()
                reader.seedAll(
                    listOf(old, new, same, untouched, rendered).associateWith { Position(22) },
                    request,
                )
            }
        }
        assertTrue(menu.mark(mapOf(old to Position(), new to done, same to done)) {})
        release.complete(Unit)
        delayed.await()
        assertEquals(Position(), reader.read(old).openingPosition)
        assertEquals(done, reader.read(new).seededCataloguePosition(Position(22)))
        assertEquals(done, reader.read(same).openingPosition)
        assertEquals(Position(22), reader.read(untouched).openingPosition)
        assertEquals(Position(7), reader.read(rendered).localPosition)
        assertEquals(Position(22), reader.read(rendered).seededCataloguePosition(Position(22)))
        reader.withCatalogueRead(prefix) { fresh ->
            reader.seedAll(mapOf(old to Position(18), new to Position(9), same to Position()), fresh)
        }
        assertEquals(Position(18), reader.read(old).openingPosition)
        assertEquals(Position(9), reader.read(new).openingPosition)
        assertEquals(Position(), reader.read(same).openingPosition)
    }

    @Test
    fun catalogueFinishingDuringMarkDoesNotCountAsAnInterveningPageTurn() = runTest {
        val journal = ProgressJournal(journalContext())
        val prefix = "komga://book/directory-write/"
        val book = prefix + "1"
        journal.withCatalogueRead(prefix) { request ->
            val result = journal.markOutcome(mapOf(book to Position())) {
                journal.seedAll(mapOf(book to Position(23)), request)
            }
            assertEquals(MarkOutcome.Applied, result)
        }
        assertEquals(Position(), journal.read(book).openingPosition)
    }

    @Test
    fun failedAndOtherAccountMarksDoNotBlockAValidDirectoryRefresh() = runTest {
        val journal = ProgressJournal(journalContext())
        val prefix = "komga://book/directory-a/"
        val book = prefix + "1"
        val other = "komga://book/directory-b/1"
        journal.withCatalogueRead(prefix) { request ->
            val failure = runCatching { journal.mark(mapOf(book to Position())) { throw IOException("failed") } }
            assertTrue(failure.exceptionOrNull() is IOException)
            assertTrue(journal.mark(mapOf(other to Position(64, true))) {})
            journal.seedAll(mapOf(book to Position(12), other to Position(5)), request)
        }
        assertEquals(Position(12), journal.read(book).openingPosition)
        assertEquals(Position(64, true), journal.read(other).openingPosition)
    }

    @Test
    fun menuMarksSkipPendingProgressAndNeverReplaceAnInterveningPageTurn() = runTest {
        val key = "komga://book/test/book"
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position(13))
        val targets = mapOf(key to Position())
        assertFalse(journal.mark(targets) { journal.record(key, Position(14), scheduleNow = false) })
        assertFalse(journal.mark(targets) { error("do not send") })
        assertEquals(Position(14), journal.read(key).pending)
    }

    @Test
    fun markingBooksAndSeriesExposesAStatusForTheShelfFailureMessage() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .message("Unavailable").code(503).body("".toResponseBody()).build()
        }.build()
        val client = KomgaApiClient(KomgaConnection(baseUrl = "https://fixture.invalid"), http)
        val requests = listOf<suspend () -> Unit>(
            { client.deleteReadProgress("book") },
            { client.markSeriesRead("series") },
            { client.markSeriesUnread("series") },
        )
        for (request in requests) {
            val error = runCatching { request() }.exceptionOrNull()
            assertEquals(503, (error as? KomgaException)?.statusCode)
        }
    }

    @Test
    fun acceptedSeriesWriteIsNotRetryableWhenALocalPageChangesDuringSend() = runTest {
        val book = "komga://book/test/1"
        val sibling = "komga://book/test/2"
        val journal = ProgressJournal(journalContext())
        journal.seed(book, Position(5))
        journal.seed(sibling, Position(8))
        val targets = mapOf(book to Position(), sibling to Position())
        val accepted = journal.markOutcome(targets) {
            journal.record(book, Position(6), scheduleNow = false)
        }
        assertEquals(MarkOutcome.AcceptedWithLocalChange, accepted)
        assertEquals(Position(6), journal.read(book).pending)
        assertEquals(Position(), journal.read(sibling).openingPosition)
        assertEquals(MarkOutcome.Blocked, journal.markOutcome(targets) { error("must not send") })
        assertEquals(MarkOutcome.Applied, journal.markOutcome(mapOf(sibling to Position(64, true))) {})
        assertEquals(Position(64, true), journal.read(sibling).openingPosition)
    }

    @Test
    fun catalogueChangesBeforeFirstFrameNeverAuthorizeOverwritingTheNewServerPosition() = runTest {
        val key = "komga://book/test/book"
        for (remote in listOf(18, 6)) {
            val journal = ProgressJournal(journalContext())
            journal.seedAll(mapOf(key to Position(6)))
            journal.seedAll(mapOf(key to Position(18)))
            journal.record(key, Position(6), scheduleNow = false)
            val client = mockk<KomgaApiClient>()
            coEvery { client.getBook("book", true) } returns
                BookDto("book", "fixture", readProgress = ReadProgressDto(page = remote))
            assertTrue(syncKomgaProgress(key, journal, client))
            coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
            val after = journal.read(key)
            assertEquals(Position(6), after.localPosition)
            assertEquals(if (remote == 18) Position(18) else null, after.conflict)
            assertEquals(if (remote == 18) Position(6) else null, after.pending)
        }
    }

    @Test
    fun untouchedChapterCanReceiveARealServerPageInsteadOfOpeningOnPageOne() {
        val key = "komga://book/test/never-opened"
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position()) // An unread chapter cached by 0.5.2.
        journal.seedAll(mapOf(key to Position(6)))
        assertEquals(Position(6), journal.read(key).baseline)
        assertEquals(null, journal.read(key).review(Position(6)).conflict)
    }

    @Test
    fun adjacentBookFollowsCatalogueUntilItActuallyRendersThenHonorsTheDevice() {
        val key = "komga://book/test/adjacent"
        val journal = ProgressJournal(journalContext())
        journal.seedAll(mapOf(key to Position(2)))
        journal.seedAll(mapOf(key to Position(6)))
        assertEquals(Position(6), journal.read(key).baseline)
        journal.record(key, Position(6), scheduleNow = false)
        journal.seedAll(mapOf(key to Position(10)))
        assertEquals(BookProgress(Position(6)), journal.read(key))
        assertEquals(Position(10), journal.read(key).review(Position(10)).conflict)
        journal.record(key, Position(9), scheduleNow = false)
        journal.seedAll(mapOf(key to Position(15)))
        assertEquals(BookProgress(Position(6), Position(9)), journal.read(key))
    }

    @Test
    fun shorterCachedEditionCannotCompleteALongerBookButStillUploadsItsRealPage() = runTest {
        val client = directoryClient()
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position(3))
        journal.record(key, Position(4, completed = true), scheduleNow = false)
        coEvery { client.getBook("7", true) } returns sixthPage.copy(
            media = MediaDto(pagesCount = 16), readProgress = ReadProgressDto(page = 3),
        )
        coEvery { client.updateReadProgress("7", 4, false) } returns Unit
        assertTrue(syncKomgaProgress(key, journal, client))
        coVerify(exactly = 1) { client.updateReadProgress("7", 4, false) }
        coVerify(exactly = 0) { client.updateReadProgress(any(), any(), true) }
        assertEquals(BookProgress(Position(4)), journal.read(key))
    }

    @Test
    fun unknownOrMatchingPageCountPreservesNormalCompletion() = runTest {
        for (count in listOf(0, 4)) {
            val client = directoryClient()
            val journal = ProgressJournal(journalContext())
            journal.seed(key, Position(3))
            journal.record(key, Position(4, true), scheduleNow = false)
            coEvery { client.getBook("7", true) } returns sixthPage.copy(
                media = MediaDto(pagesCount = count), readProgress = ReadProgressDto(page = 3),
            )
            coEvery { client.updateReadProgress("7", 4, true) } returns Unit
            assertTrue(syncKomgaProgress(key, journal, client))
            coVerify(exactly = 1) { client.updateReadProgress("7", 4, true) }
            assertEquals(BookProgress(Position(4, true)), journal.read(key))
        }
    }

    @Test
    fun foregroundReviewReconcilesOldCompletionWithoutLosingANewerPageTurn() {
        for (turnAgain in listOf(false, true)) {
            val journal = ProgressJournal(journalContext())
            journal.seed(key, Position(3))
            journal.record(key, Position(4, true), scheduleNow = false)
            assertTrue(journal.beginSend(key, journal.read(key)))
            if (turnAgain) journal.record(key, Position(5), scheduleNow = false)
            val result = journal.review(key, journal.read(key), Position(4), pageCount = 16)
            val expected = BookProgress(Position(4), pending = Position(5).takeIf { turnAgain })
            assertEquals(expected, result)
            assertEquals(expected, journal.read(key))
        }
    }

    @Test
    fun differentEditionStillRespectsRemoteAcknowledgmentsAndConcurrentEdits() = runTest {
        for (remote in listOf(Position(4), Position(16, true), Position(6))) {
            val client = directoryClient()
            val journal = ProgressJournal(journalContext())
            journal.seed(key, Position(3))
            journal.record(key, Position(4, true), scheduleNow = false)
            coEvery { client.getBook("7", true) } returns sixthPage.copy(
                media = MediaDto(pagesCount = 16), readProgress = ReadProgressDto(remote.page, remote.completed),
            )
            assertTrue(syncKomgaProgress(key, journal, client))
            coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
            val expected = if (remote == Position(6)) {
                BookProgress(Position(3), pending = Position(4), conflict = remote)
            } else BookProgress(remote)
            assertEquals(expected, journal.read(key))
        }
    }

    @Test
    fun longerOfflineCopyRetainsItsPendingPageWithoutSendingAnInvalidEnd() = runTest {
        for (local in listOf(Position(16, true), Position(12), Position(4))) {
            val client = directoryClient()
            val journal = ProgressJournal(journalContext())
            journal.seed(key, Position(3))
            journal.record(key, local, scheduleNow = false)
            coEvery { client.getBook("7", true) } returns sixthPage.copy(
                media = MediaDto(pagesCount = 4), readProgress = ReadProgressDto(page = 3),
            )
            val error = runCatching { syncKomgaProgress(key, journal, client) }.exceptionOrNull()
            assertTrue(error is KomgaProgressOutOfRange)
            assertTrue(shouldDropKomgaProgressRetry(requireNotNull(error), 0))
            assertEquals(BookProgress(Position(3), Position(local.page)), journal.read(key))
            coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
        }
    }

    @Test
    fun manualRetryWaitsForTheSameBookWorkerAndDoesNotRepeatItsPatch() = runTest {
        val key = "komga://book/test/book"
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position(27))
        journal.record(key, Position(31), scheduleNow = false)
        val client = mockk<KomgaApiClient>()
        val response = CompletableDeferred<Unit>()
        coEvery { client.getBook("book", true) } coAnswers {
            response.await()
            BookDto("book", "fixture", readProgress = ReadProgressDto(page = 27))
        }
        coEvery { client.updateReadProgress("book", 31, false) } returns Unit

        val worker = async(start = CoroutineStart.UNDISPATCHED) { syncKomgaProgress(key, journal, client) }
        val retry = async(start = CoroutineStart.UNDISPATCHED) { syncKomgaProgress(key, journal, client) }
        coVerify(exactly = 1) { client.getBook("book", true) }
        response.complete(Unit)
        assertTrue(worker.await())
        assertTrue(retry.await())
        coVerify(exactly = 1) { client.updateReadProgress("book", 31, false) }
        assertEquals(BookProgress(Position(31)), journal.read(key))
    }

    @Test
    fun cancellationAfterSendingLeavesAnAmbiguousPatchForTheNextGetToReconcile() = runTest {
        val key = "komga://book/test/book"
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position(27))
        journal.record(key, Position(31), scheduleNow = false)
        val client = mockk<KomgaApiClient>()
        var remote = 27
        coEvery { client.getBook("book", true) } coAnswers {
            BookDto("book", "fixture", readProgress = ReadProgressDto(page = remote))
        }
        coEvery { client.updateReadProgress("book", 31, false) } coAnswers {
            remote = 31
            awaitCancellation()
        }
        val retry = async(start = CoroutineStart.UNDISPATCHED) { syncKomgaProgress(key, journal, client) }
        retry.cancelAndJoin()
        assertEquals(Position(31), journal.read(key).sending)
        assertTrue(syncKomgaProgress(key, journal, client))
        coVerify(exactly = 1) { client.updateReadProgress("book", 31, false) }
        assertEquals(BookProgress(Position(31)), journal.read(key))
    }

    @Test
    fun switchDuringManualGetLeavesTheOldBookPendingWithoutPatching() = runTest {
        val key = "komga://book/test/book"
        val journal = ProgressJournal(journalContext())
        journal.seed(key, Position(27))
        journal.record(key, Position(31), scheduleNow = false)
        val client = mockk<KomgaApiClient>()
        var current = true
        coEvery { client.getBook("book", true) } coAnswers {
            current = false
            BookDto("book", "fixture", readProgress = ReadProgressDto(page = 27))
        }
        assertFalse(syncKomgaProgress(key, journal, client) { current })
        assertEquals(BookProgress(Position(27), Position(31)), journal.read(key))
        coVerify(exactly = 0) { client.updateReadProgress(any(), any(), any()) }
    }

    @Test
    fun lostPatchResponseAndRestartDeliverLatestPageAndPreserveExternalConflict() = runBlocking {
        val entries = mutableMapOf<String, String>()
        val context = journalContext(entries)
        val journal = ProgressJournal(context)
        val key = "komga://book/test/book"
        var serverPage = 1
        val patches = mutableListOf<Int>()
        var gets = 0
        var editOnGet = false
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
            when (request.method) {
                "GET" -> {
                    assertEquals("/api/v1/books/book", request.url.encodedPath)
                    gets++
                    if (editOnGet) journal.record(key, Position(gets + 10), scheduleNow = false)
                    val book = """{"id":"book","name":"fixture","readProgress":{"page":$serverPage}}"""
                    response.code(200).body(book.toResponseBody()).build()
                }
                "PATCH" -> {
                    assertEquals("/api/v1/books/book/read-progress", request.url.encodedPath)
                    val buffer = Buffer()
                    requireNotNull(request.body).writeTo(buffer)
                    serverPage = Json.parseToJsonElement(buffer.readUtf8()).jsonObject.getValue("page").jsonPrimitive.int
                    patches.add(serverPage)
                    if (patches.size == 1) {
                        journal.record(key, Position(3), scheduleNow = false)
                        throw IOException("response lost after server committed PATCH")
                    }
                    response.code(204).body("".toResponseBody()).build()
                }
                else -> error("Unexpected HTTP method")
            }
        }.build()
        val client = KomgaApiClient(KomgaConnection(baseUrl = "https://fixture.invalid"), http)
        journal.seed(key, Position(1))
        journal.record(key, Position(2), scheduleNow = false)
        val failure = runCatching { syncKomgaProgress(key, journal, client) }.exceptionOrNull()
        org.junit.jupiter.api.Assertions.assertInstanceOf(IOException::class.java, failure)
        assertEquals(2, serverPage)
        val downgradeRows = entries.mapValues { Json.decodeFromString<LegacyProgress>(it.value) }
        assertEquals(Position(3), downgradeRows.getValue(key).pending)
        val marker = downgradeRows.filterKeys { it != key }.values.single()
        assertEquals(LegacyProgress(baseline = Position(2)), marker)
        // A build preceding the downgrade fix stored this same outstanding PATCH inline.
        entries.clear()
        entries[key] = """{"baseline":{"page":1},"pending":{"page":3},"sending":{"page":2}}"""
        val recovered = ProgressJournal(context)
        assertEquals(Position(2), recovered.read(key).sending)
        assertEquals(downgradeRows, entries.mapValues { Json.decodeFromString<LegacyProgress>(it.value) })
        syncKomgaProgress(key, recovered, client)
        assertEquals(listOf(2, 3), patches)
        assertEquals(3, serverPage)
        assertEquals(BookProgress(baseline = Position(3)), recovered.read(key))

        recovered.record(key, Position(4), scheduleNow = false)
        serverPage = 8
        syncKomgaProgress(key, recovered, client)
        assertEquals(3, gets)
        assertEquals(listOf(2, 3), patches)
        assertEquals(8, serverPage)
        assertEquals(Position(8), recovered.read(key).conflict)

        // The user defers the prompt, reads another page, and an older GET and dialog return.
        val shown = recovered.read(key)
        recovered.record(key, Position(5), scheduleNow = false)
        assertNull(recovered.review(key, shown, Position(1)))
        assertFalse(recovered.resolve(key, shown, useLocal = false))
        syncKomgaProgress(key, recovered, client)
        assertEquals(3, gets)
        assertEquals(listOf(2, 3), patches)
        val updated = ProgressJournal(context).read(key)
        assertEquals(Position(5), updated.pending)
        assertEquals(Position(8), updated.conflict)
        assertTrue(recovered.resolve(key, updated, useLocal = false))
        assertEquals(BookProgress(baseline = Position(8)), recovered.read(key))
        assertNull(recovered.review(key, updated, Position(5)))
        assertEquals(8, serverPage)

        // A page turn during every GET must release the worker, leaving just the latest edit.
        recovered.record(key, Position(9), scheduleNow = false)
        editOnGet = true
        assertFalse(syncKomgaProgress(key, recovered, client))
        assertEquals(5, gets)
        assertEquals(Position(15), recovered.read(key).pending)
        editOnGet = false
        assertTrue(syncKomgaProgress(key, recovered, client))
        assertEquals(listOf(2, 3, 15), patches)
        assertEquals(BookProgress(Position(15)), recovered.read(key))
    }
}

@Serializable
private data class LegacyProgress(
    val baseline: Position? = null,
    val pending: Position? = null,
    val conflict: Position? = null,
)
