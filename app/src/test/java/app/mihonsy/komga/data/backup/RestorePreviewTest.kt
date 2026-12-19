package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.backup.KomihoBackup.BackupEnvelope
import app.mihonsy.komga.data.backup.KomihoBackup.BackupPayload
import app.mihonsy.komga.data.backup.KomihoBackup.PrefEntry
import app.mihonsy.komga.data.cloud115.Cloud115SyncConn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class RestorePreviewTest {
    private val selected = KomihoSync.DEFAULT_CONTENT
    private val all = selected + setOf(
        KomihoSync.CONTENT_DISPLAY_PREFS, KomihoSync.CONTENT_KOMGA_HOME, KomihoSync.CONTENT_READER_SETTINGS,
    )
    private val sources = listOf(KomgaConnection(baseUrl = "https://example.test"))
    private val payload = BackupPayload(
        komgaPrefs = listOf(PrefEntry("connections", 0, Json.encodeToString(sources))),
        webDavConnections = listOf(KomihoBackup.WebDavConn("id", "NAS", "https://dav.test", "", "")),
        localChapters = listOf(KomihoBackup.BkChapter("books", "one", "Chapter one")),
        localHistory = listOf(KomihoBackup.BkHistory("books", "one")),
        localBookmarks = listOf(KomihoBackup.BkBookmark("books", "one", 2, 1)),
        categories = listOf(KomihoBackup.BkCategory(1, "Fiction", 0, 0)),
    )

    private fun envelope(data: BackupPayload) = Json.encodeToString(BackupEnvelope(data = Json.encodeToString(data)))

    private fun archive(data: BackupPayload, password: String? = null) = ByteArrayOutputStream().also {
        KomihoBackup.writeEnvelope(envelope(data), password, it)
    }.toByteArray()

    @Test
    fun previewUsesSelectedSnapshotAndDoesNotNeedOriginalBytesOrPasswordAgain() {
        val bytes = archive(payload, "test-only")
        val selection = selected.toMutableSet()
        val preview = KomihoBackup.prepareRestore(bytes, "test-only", selection)
        bytes.fill(0)
        selection.clear()
        assertTrue(preview.replacesKomgaAccounts)
        assertEquals(1, preview.komgaAccounts)
        assertEquals(2, preview.sources)
        assertEquals(1, preview.chapters)
        assertEquals(1, preview.history)
        assertEquals(1, preview.bookmarks)
        assertEquals(1, preview.categories)
    }

    @Test
    fun warningDistinguishesMissingListFromReplacingWithAnEmptyList() {
        val empty = payload.copy(komgaPrefs = listOf(PrefEntry("connections", 0, "[]")))
        val replacing = KomihoBackup.prepareRestore(archive(empty), null, selected)
        assertTrue(replacing.replacesKomgaAccounts)
        assertEquals(0, replacing.komgaAccounts)
        val ignored = KomihoBackup.prepareRestore(archive(payload), null, emptySet())
        assertFalse(ignored.replacesKomgaAccounts)
        assertNull(ignored.komgaAccounts)
        val redacted = KomihoBackup.prepareRestore(archive(payload.copy(credentialsOmitted = true)), null, selected)
        assertFalse(redacted.replacesKomgaAccounts)
        assertEquals(1, redacted.komgaAccounts)
        val legacy = payload.copy(komgaPrefs = listOf(PrefEntry(KomgaPreferences.KEY_BASE_URL, 0, "http://old.test")))
        assertTrue(KomihoBackup.prepareRestore(envelope(legacy).toByteArray(), null, selected).replacesKomgaAccounts)
    }

    @Test
    fun badInputFailsBeforeConfirmation() {
        for (bad in listOf(
            PrefEntry("connections", 0, "broken"),
            PrefEntry("invalid", 1, "oops"),
            PrefEntry("invalid", 5, "{broken}"),
        )) {
            val bytes = archive(payload.copy(komgaPrefs = listOf(bad)))
            assertThrows(IllegalArgumentException::class.java) {
                KomihoBackup.prepareRestore(bytes, null, selected)
            }
        }
        val encrypted = archive(payload, "test-password")
        assertThrows(Exception::class.java) { KomihoBackup.prepareRestore(encrypted, "incorrect", selected) }
        val future = Json.encodeToString(BackupEnvelope(version = 2, data = "{}")).toByteArray()
        assertThrows(KomihoBackup.UnsupportedFormat::class.java) { KomihoBackup.prepareRestore(future, null, selected) }
    }

    private fun checkRefused(data: BackupPayload) {
        assertThrows(IllegalArgumentException::class.java) {
            KomihoBackup.prepareRestore(envelope(data).toByteArray(), null, all)
        }
        for (push in listOf(false, true)) {
            val plan = KomihoBackup.syncPlan(data, push, all)
            assertEquals(SyncProblem.UNSUPPORTED_FORMAT, plan.problem)
            assertNull(plan.restore)
        }
    }

    @Test
    fun parseableValuesWithTheWrongPreferenceTypeCannotBreakTheNextLaunch() {
        for (bad in listOf(
            PrefEntry(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, 1, "1"),
            PrefEntry(KomgaPreferences.KEY_CACHE_LIMIT_MB, 0, "20"),
            PrefEntry(KomgaPreferences.KEY_REMOTE_FALLBACK_CONFIRM_MB, 2, "30"),
            PrefEntry(KomgaPreferences.KEY_THEME_MODE, 4, "true"),
            PrefEntry(KomgaPreferences.KEY_LIBRARY_PORTRAIT_COLUMNS, 0, "2"),
            PrefEntry(KomgaPreferences.KEY_READER_DOUBLE_PAGE, 0, "true"),
            PrefEntry(KomgaPreferences.KEY_SHOW_TITLES, 1, "1"),
            PrefEntry(KomgaPreferences.KEY_CONNECTIONS, 5, "[]"),
        )) {
            checkRefused(BackupPayload(komgaPrefs = listOf(bad)))
        }
    }

    @Test
    fun ambiguousKeysAndSourceIdsAreRejectedBeforeEitherRestorePathCanMerge() {
        val a = sources.single().copy(id = "a")
        val duplicated = listOf(a, a.copy(baseUrl = "https://second.test"))
        val entry = PrefEntry("connections", 0, Json.encodeToString(duplicated))
        val dav = payload.webDavConnections.single()
        val smb = KomihoBackup.SmbConn("s", "Share", "nas", 445, "books", "", "", "", "")
        val cloud = Cloud115SyncConn("c", "Cloud", "11")
        val active = PrefEntry(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, 0, "a")
        for (omitted in listOf(true, false)) {
            checkRefused(BackupPayload(komgaPrefs = listOf(entry), credentialsOmitted = omitted))
        }
        checkRefused(BackupPayload(komgaPrefs = payload.komgaPrefs + PrefEntry("connections", 0, "[]")))
        checkRefused(BackupPayload(komgaPrefs = listOf(active, active.copy(v = "b"))))
        checkRefused(BackupPayload(webDavConnections = listOf(dav, dav.copy(user = "different"))))
        checkRefused(BackupPayload(smbConnections = listOf(smb, smb.copy(share = "other"))))
        checkRefused(BackupPayload(cloud115Connections = listOf(cloud, cloud.copy(name = "other"))))
    }

    @Test
    fun excludedPreferencesDoNotBlockAPartialPullButCannotBePushedAway() {
        val historyOnly = setOf(KomihoSync.CONTENT_SMB_HISTORY)
        val history = KomihoBackup.BkHistory("smb://s/books", "smb://s/books/1")
        val bad = PrefEntry(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, 1, "1")
        val remote = BackupPayload(komgaPrefs = listOf(bad, bad), localHistory = listOf(history))
        val ignored = KomihoBackup.prepareRestore(envelope(remote).toByteArray(), null, historyOnly)
        assertNull(ignored.komgaAccounts)
        val pull = KomihoBackup.syncPlan(remote, false, historyOnly)
        assertEquals(BackupPayload(localHistory = listOf(history)), pull.restore)
        assertEquals(SyncProblem.CONTENT_MISMATCH, KomihoBackup.syncPlan(remote, true, historyOnly).problem)
    }

    @Test
    fun olderConnectionsWithDistinctUrlsAndSupportedExtraPreferenceTypesRoundTrip() {
        val old = sources.single()
        val other = old.copy(baseUrl = "https://second.test")
        val accounts = listOf(old, other)
        val data = BackupPayload(
            komgaPrefs = listOf(
                PrefEntry("connections", 0, Json.encodeToString(accounts)),
                PrefEntry(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, 0, old.baseUrl),
                PrefEntry(KomgaPreferences.KEY_HOME_SECTION_LIMIT, 1, "8"),
                PrefEntry(KomgaPreferences.KEY_THEME_DARK_AMOLED, 4, "true"),
                PrefEntry(KomgaPreferences.KEY_READER_MODE, 0, "legacy"),
                PrefEntry("legacy_time", 2, "9000000000"),
                PrefEntry("legacy_scale", 3, "0.25"),
                PrefEntry("legacy_flags", 5, """["one", "two"]"""),
            ),
        )
        assertEquals(2, KomihoBackup.prepareRestore(envelope(data).toByteArray(), null, all).komgaAccounts)
        assertEquals(data, KomihoBackup.syncPlan(data, true, all).restore)
        for (omitted in listOf(false, true)) {
            val ids = mutableMapOf<String, String>()
            val merged = KomihoBackup.mergeSyncKomga(listOf(old), accounts, ids, omitted)
            assertEquals(accounts, merged)
            assertEquals(accounts.associate { it.baseUrl to it.baseUrl }, ids)
            assertEquals(accounts, KomihoBackup.mergeSyncKomga(merged, accounts, ids, omitted))
        }
    }

    @Test
    fun syncAndManualRestoreSkipConcurrentWorkAndReleaseOnFailureAndCancellation() {
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val active = launch {
                KomihoSync.tryExclusive<Unit> {
                    started.complete(Unit)
                    awaitCancellation()
                }
            }
            started.await()
            try {
                assertTrue(KomihoSync.busy)
                assertNull(KomihoSync.tryExclusive<Unit> { error("Concurrent work started") })
            } finally {
                active.cancelAndJoin()
            }
            assertFalse(KomihoSync.busy)
            val failed = runCatching { KomihoSync.tryExclusive<Unit> { throw IOException() } }
            assertTrue(failed.exceptionOrNull() is IOException)
            assertEquals("done", KomihoSync.tryExclusive { "done" })
            assertFalse(KomihoSync.busy)
        }
    }
}
