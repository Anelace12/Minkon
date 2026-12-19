package app.mihonsy.komga.data

import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.download.KomgaBookDownloader
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.source.KomgaSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class KomgaConnectionSnapshotTest {
    @Test
    fun readerScopePreservesExistingHistoryDownloadsAndJournalKeys() {
        val first = KomgaConnection(id = "", baseUrl = "https://books.invalid///")
        for (connection in listOf(
            first,
            first.copy(id = "a", apiKey = "sample🔑"),
            first.copy(id = "a", authType = KomgaAuthType.BASIC, username = "读者", password = "sample"),
            first.copy(id = "b", baseUrl = "http://books.invalid:8080/示例"),
        )) {
            val user = if (connection.authType == KomgaAuthType.BASIC) connection.username else connection.apiKey
            val oldIdentity = listOf(connection.id, connection.baseUrl.trimEnd('/'), connection.authType.name, user)
                .joinToString("\u0000")
            val oldScope = java.security.MessageDigest.getInstance("SHA-256").digest(oldIdentity.toByteArray())
                .joinToString("") { "%02x".format(it) }
            assertEquals(oldScope, connection.readerScope())
            assertEquals("komga://book/$oldScope/1", KomgaApiClient(connection).bookUrl("1"))
        }
    }

    @Test
    fun readerDownloadsUseTheChapterAccountEvenWhenTheOtherAccountIsActive() {
        val active = KomgaConnection("a", baseUrl = "https://example.invalid", apiKey = "a")
        val other = active.copy(id = "b", apiKey = "b")
        var raw = Json.encodeToString(listOf(active, other))
        val storage = mockk<SharedPreferences> {
            every { contains(KomgaPreferences.KEY_CONNECTIONS) } returns true
            every { getString(KomgaPreferences.KEY_CONNECTIONS, null) } answers { raw }
            every { getString(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, "") } returns active.id
        }
        val context = mockk<Context> {
            every { applicationContext } returns this
            every { getSharedPreferences("komga_connection", Context.MODE_PRIVATE) } returns storage
        }
        val source = KomgaSource(context)
        val chapter = KomgaApiClient(other).bookUrl("same-id")
        assertNull(source.forUrlOrNull("komga://book/same-id"))
        val client = requireNotNull(source.forUrlOrNull(chapter)).apiClient()
        assertEquals(other.readerScope(), client.readerScope)
        val wrongStore = mockk<KomgaDownloadStore> { every { partition } returns active.readerScope() }
        assertThrows(IllegalArgumentException::class.java) { KomgaBookDownloader(client, wrongStore) }
        raw = Json.encodeToString(listOf(active))
        assertNull(source.forUrlOrNull(chapter))
        assertEquals(active.readerScope(), source.forUrl("komga://book/same-id").readerPartition)
    }

    @Test
    fun readsSelectedSourceAndRotatedCredentialsThroughTheSamePreferencesInstance() {
        val first = KomgaConnection("first", baseUrl = "https://one.invalid", apiKey = "old")
        val second = KomgaConnection("second", baseUrl = "https://two.invalid", apiKey = "other")
        var active = first.id
        var raw = Json.encodeToString(listOf(first, second))
        val storage = mockk<SharedPreferences> {
            every { contains(KomgaPreferences.KEY_CONNECTIONS) } returns true
            every { getString(KomgaPreferences.KEY_CONNECTIONS, null) } answers { raw }
            every { getString(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, "") } answers { active }
        }
        val context = mockk<Context> {
            every { applicationContext } returns this
            every { getSharedPreferences("komga_connection", Context.MODE_PRIVATE) } returns storage
        }
        val preferences = KomgaPreferences(context)
        assertEquals(first, preferences.connection())
        active = second.id
        assertEquals(second, preferences.connection())
        val rotated = first.copy(apiKey = "new")
        raw = Json.encodeToString(listOf(rotated, second))
        active = rotated.id
        assertEquals(rotated, preferences.connection())
        assertEquals(second, preferences.getConnection(second.id))
    }
}
