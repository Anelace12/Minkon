package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.ReadProgressDto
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
