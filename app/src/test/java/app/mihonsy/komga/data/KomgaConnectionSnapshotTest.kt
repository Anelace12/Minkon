package app.mihonsy.komga.data

import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.download.KomgaBookDownloader
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.source.KomgaSource
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.verify
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class KomgaConnectionSnapshotTest {
    private fun preferences(storage: SharedPreferences): KomgaPreferences {
        val context = mockk<Context> {
            every { applicationContext } returns this
            every { getSharedPreferences("komga_connection", Context.MODE_PRIVATE) } returns storage
        }
        return KomgaPreferences(context)
    }

    @Test
    fun warmUpAndFirstCompositionShareOneDecryption() {
        checkOverlappingReads(restore = false)
    }

    @Test
    fun restoredListDoesNotWaitForOldDecryptionOrGetReplacedByIt() {
        checkOverlappingReads(restore = true)
    }

    private fun checkOverlappingReads(restore: Boolean) {
        val first = KomgaConnection("first", baseUrl = "https://one.invalid", apiKey = "enc1:fixture")
        val other = KomgaConnection("other", baseUrl = "https://two.invalid", apiKey = "other")
        val raw = AtomicReference(Json.encodeToString(listOf(first)))
        val decrypting = CountDownLatch(1)
        val secondRead = CountDownLatch(1)
        val release = CountDownLatch(1)
        val storage = mockk<SharedPreferences> {
            every { contains(KomgaPreferences.KEY_CONNECTIONS) } returns true
            every { getString(KomgaPreferences.KEY_CONNECTIONS, null) } answers {
                if (decrypting.count == 0L) secondRead.countDown()
                raw.get()
            }
        }
        val prefs = preferences(storage)
        mockkObject(KomgaCredentialCrypto) {
            every { KomgaCredentialCrypto.decryptStored(first.apiKey) } answers {
                decrypting.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                "decoded"
            }
            val pool = Executors.newFixedThreadPool(2)
            try {
                val warmUp = pool.submit<List<KomgaConnection>> { prefs.connections() }
                assertTrue(decrypting.await(5, TimeUnit.SECONDS))
                if (restore) raw.set(Json.encodeToString(listOf(other)))
                val ui = pool.submit<List<KomgaConnection>> { prefs.connections() }
                assertTrue(secondRead.await(5, TimeUnit.SECONDS))
                if (restore) assertEquals(listOf(other), ui.get(5, TimeUnit.SECONDS))
                release.countDown()
                val result = ui.get(5, TimeUnit.SECONDS)
                assertEquals(listOf(if (restore) other else first.copy(apiKey = "decoded")), result)
                assertSame(result, warmUp.get(5, TimeUnit.SECONDS))
                assertSame(result, prefs.connections())
                verify(exactly = 1) { KomgaCredentialCrypto.decryptStored(first.apiKey) }
            } finally {
                release.countDown()
                pool.shutdownNow()
            }
        }
    }

    @Test
    fun failedLegacyEncryptionLeavesOldKeysAndRetriesMigrationOnSameInstance() {
        val original = mapOf(
            KomgaPreferences.KEY_BASE_URL to "https://books.invalid",
            KomgaPreferences.KEY_API_KEY to "legacy",
        )
        val values = original.toMutableMap()
        val pending = mutableMapOf<String, String>()
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            pending[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            pending.remove(firstArg<String>())
            editor
        }
        every { editor.apply() } answers {
            values.clear()
            values.putAll(pending)
        }
        val storage = mockk<SharedPreferences> {
            every { contains(any()) } answers { values.containsKey(firstArg()) }
            every { getString(any(), any()) } answers { values[firstArg<String>()] ?: secondArg<String>() }
            every { getString(any(), null) } answers { values[firstArg<String>()] }
            every { edit() } answers {
                pending.clear()
                pending.putAll(values)
                editor
            }
        }
        val prefs = preferences(storage)
        mockkObject(KomgaCredentialCrypto) {
            every { KomgaCredentialCrypto.encrypt("legacy") } throws IllegalStateException("keystore") andThen "enc1:fixture"
            assertThrows(IllegalStateException::class.java) { prefs.hasConnection() }
            assertEquals(original, values)
            verify(exactly = 0) { editor.apply() }

            val connection = prefs.connections().single()
            assertEquals("legacy", connection.apiKey)
            assertEquals(connection.id, values[KomgaPreferences.KEY_ACTIVE_CONNECTION_ID])
            assertFalse(KomgaPreferences.KEY_API_KEY in values)
            val saved = Json.decodeFromString<List<KomgaConnection>>(values.getValue(KomgaPreferences.KEY_CONNECTIONS))
            assertEquals(listOf(connection.copy(apiKey = "enc1:fixture")), saved)
            verify(exactly = 1) { editor.apply() }
        }
    }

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
        val preferences = preferences(storage)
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
