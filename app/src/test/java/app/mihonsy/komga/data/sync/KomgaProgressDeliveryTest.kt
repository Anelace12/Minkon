package app.mihonsy.komga.data.sync

import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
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
import org.junit.jupiter.api.Test
import java.io.IOException

class KomgaProgressDeliveryTest {
    @Test
    fun lostPatchResponseAndRestartDeliverLatestPageAndPreserveExternalConflict() = runBlocking {
        val entries = mutableMapOf<String, String>()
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

        val journal = ProgressJournal(context)
        val key = "komga://book/test/book"
        var serverPage = 1
        val patches = mutableListOf<Int>()
        var gets = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
            when (request.method) {
                "GET" -> {
                    assertEquals("/api/v1/books/book", request.url.encodedPath)
                    gets++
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
    }
}

@Serializable
private data class LegacyProgress(
    val baseline: Position? = null,
    val pending: Position? = null,
    val conflict: Position? = null,
)
