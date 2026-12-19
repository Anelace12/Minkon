package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.backup.KomihoBackup.BackupPayload
import app.mihonsy.komga.data.webdav.WebDavConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.crypto.AEADBadTagException

class KomihoSyncTest {
    private val conn = WebDavConnection("sync", "Sync", "https://fixture.invalid", "", "")
    private val files = mutableMapOf<String, String>()
    private val requests = mutableListOf<String>()
    private var listingStatus = 207
    private var corruptPut = false
    private var putStatus = 201
    private var missingFile = false
    private var beforeMove: (() -> Unit)? = null
    private var supportsMove = true
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val name = request.url.pathSegments.last()
        requests += "${request.method} $name"
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
        val (code, text) = when (request.method) {
            "PROPFIND" -> listingStatus to files.keys.joinToString("") { "<D:href>/komiho/backup/$it</D:href>" }
            "GET" -> if (missingFile) 404 to "" else files[name]?.let { 200 to it } ?: (404 to "")
            "MKCOL" -> 405 to ""
            "PUT" -> {
                assertEquals("*", request.header("If-None-Match"))
                if (name in files) return@addInterceptor response.code(412).body("".toResponseBody()).build()
                if (putStatus == 201) {
                    val data = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
                    files[name] = if (corruptPut) "broken" else data.toString(Charsets.ISO_8859_1)
                }
                putStatus to ""
            }
            "MOVE" -> {
                assertEquals("F", request.header("Overwrite"))
                val destination = requireNotNull(request.header("Destination")).substringAfterLast('/')
                beforeMove?.also { beforeMove = null }?.invoke()
                when {
                    !supportsMove -> 405 to ""
                    destination in files -> 412 to ""
                    else -> {
                        files[destination] = requireNotNull(files.remove(name))
                        201 to ""
                    }
                }
            }
            "DELETE" -> {
                files.remove(name)
                204 to ""
            }
            else -> error("Unexpected request")
        }
        response.code(code).body(text.toByteArray(Charsets.ISO_8859_1).toResponseBody()).build()
    }.build()
    private val snapshots = WebDavSnapshots(conn, "komiho", client)

    @Test
    fun publishFailuresKeepTheLocalMergeAndSignalReadersAndShelvesOnce() = runBlocking {
        var readers = 0
        var shelves = 0
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            KomihoSync.progressSynced.collect { readers++ }
        }
        try {
            val failures = listOf(
                WebDavSnapshots.Changed() to SyncProblem.REMOTE_CHANGED,
                WebDavSnapshots.VerificationFailed() to SyncProblem.VERIFY_FAILED,
                IOException("lost response") to SyncProblem.PUSH_FAILED,
            )
            for ((index, pair) in failures.withIndex()) {
                val (failure, problem) = pair
                var attempts = 0
                val outcome = KomihoSync.finishSync(true, true, { shelves++ }, {
                    assertEquals(index + 1, shelves)
                    attempts++
                    throw failure
                }) { requireNotNull(it).detail(restored = true) }
                yield()
                assertFalse(outcome.ok)
                assertTrue(outcome.restored)
                assertEquals("merged/${problem.name}", outcome.message)
                assertEquals(index + 1, readers)
                assertEquals(index + 1, shelves)
                assertEquals(1, attempts)
            }
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun initialPushHasNoMergeAndACompletedPullDoesNotPublish() = runBlocking {
        var readers = 0
        var shelves = 0
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            KomihoSync.progressSynced.collect { readers++ }
        }
        try {
            val initial = KomihoSync.finishSync(false, true, { shelves++ }, {
                throw WebDavSnapshots.Changed()
            }) { requireNotNull(it).detail(restored = false) }
            yield()
            assertEquals(KomihoSync.Outcome(false, "sync/REMOTE_CHANGED", restored = false), initial)
            assertEquals(0, readers)
            assertEquals(0, shelves)
            val pull = KomihoSync.finishSync(true, false, { shelves++ }, {
                error("Pull must not publish")
            }) {
                assertNull(it)
                "ok"
            }
            yield()
            assertEquals(KomihoSync.Outcome(true, "ok", restored = true), pull)
            assertEquals(1, readers)
            assertEquals(1, shelves)
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test
    fun cancelledPushKeepsTheMergeNotificationAndPropagatesCancellation() = runBlocking {
        var shelves = 0
        var reported: SyncProblem? = null
        val failure = runCatching {
            KomihoSync.finishSync(true, true, { shelves++ }, { throw CancellationException() }) {
                reported = it
                "cancelled"
            }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(SyncProblem.PUSH_FAILED, reported)
        assertEquals(1, shelves)
    }

    @Test
    fun emptyDirectoryAndMissingDirectoryCannotReportRestoredOrSignalProgressButAllowFirstPush() {
        for (status in listOf(207, 404)) {
            listingStatus = status
            assertNull(snapshots.pull().bytes)
            val restore = KomihoBackup.syncPlan(null, false, KomihoSync.DEFAULT_CONTENT)
            assertEquals(SyncProblem.NO_BACKUP, restore.problem)
            assertNull(restore.restore)
            val initial = KomihoBackup.syncPlan(null, true, KomihoSync.DEFAULT_CONTENT)
            assertNull(initial.problem)
            assertNull(initial.restore)
        }
        assertEquals(listOf("PROPFIND backup", "PROPFIND backup"), requests)
    }

    @Test
    fun listingFailuresAbortInsteadOfAllowingAnInitialPush() {
        listingStatus = 503
        assertThrows(IOException::class.java) { snapshots.pull() }
        assertEquals(listOf("PROPFIND backup"), requests)
    }

    @Test
    fun missingListedFileAndFailedWriteCannotStartRotation() {
        files.putAll(mapOf("komiho-1.zip" to "older", "komiho-2.zip" to "previous"))
        missingFile = true
        assertThrows(IOException::class.java) { snapshots.pull() }
        missingFile = false
        val previous = snapshots.pull()
        putStatus = 507
        assertThrows(IOException::class.java) { snapshots.publish(previous, "new".toByteArray(), false) }
        assertEquals(setOf("older", "previous"), files.values.toSet())
        assertTrue(requests.none { it.startsWith("DELETE") && !it.endsWith(".part") })
    }

    @Test
    fun anotherDeviceCanRecoverEncryptedSmbBookmarkAfterAnExcludedPushOrWrongPassword() {
        val series = "smb://s/books"
        val chapter = "$series/1"
        val payload = BackupPayload(
            localMangas = listOf(KomihoBackup.BkManga(1, series, "Books")),
            localChapters = listOf(KomihoBackup.BkChapter(series, chapter, "One")),
            localBookmarks = listOf(KomihoBackup.BkBookmark(series, chapter, 5, 2)),
        )
        val envelope = KomihoBackup.BackupEnvelope(appVersion = "0.5.2", data = Json.encodeToString(payload))
        val output = ByteArrayOutputStream()
        KomihoBackup.writeEnvelope(Json.encodeToString(envelope), "test-password", output)
        snapshots.publish(snapshots.pull(), output.toByteArray(), encrypted = true)
        fun download(password: String): BackupPayload {
            val bytes = WebDavSnapshots(conn, "komiho", client).pull().bytes!!
            return KomihoBackup.decodePayload(KomihoBackup.readBackupBytes(bytes, password))
        }
        assertThrows(AEADBadTagException::class.java) { download("wrong-password") }
        val limited = KomihoSync.DEFAULT_CONTENT - KomihoSync.CONTENT_SMB_HISTORY
        val blocked = KomihoBackup.syncPlan(download("test-password"), true, limited)
        assertEquals(SyncProblem.CONTENT_MISMATCH, blocked.problem)
        val recovered = KomihoBackup.syncPlan(download("test-password"), false, KomihoSync.DEFAULT_CONTENT)
        assertEquals(payload.localBookmarks, recovered.restore?.localBookmarks)
    }

    @Test
    fun rotateOnlyManagedOlderFilesAndKeepTheMergedBackup() {
        files.putAll(mapOf("komiho-9.zip" to "older", "komiho-10.kmh" to "previous", "komiho-notes.txt" to "other"))
        val previous = snapshots.pull()
        assertEquals("previous", previous.bytes!!.decodeToString())
        snapshots.publish(previous, "new".toByteArray(), encrypted = true)
        snapshots.publish(snapshots.pull(), "newer".toByteArray(), encrypted = true)
        snapshots.publish(snapshots.pull(), "newest".toByteArray(), encrypted = true)
        assertEquals(setOf("older", "previous", "other", "newer", "newest"), files.values.toSet())
        assertEquals("newest", snapshots.pull().bytes!!.decodeToString())
        assertEquals(1, requests.count { it.startsWith("DELETE") && it.endsWith(".kmh") })
    }

    @Test
    fun failedReadbackDoesNotRotateAndInterveningUploadStopsAPush() {
        files.putAll(mapOf("komiho-1.zip" to "older", "komiho-2.zip" to "previous"))
        val previous = snapshots.pull()
        files["komiho-3.zip"] = "other device"
        assertThrows(IOException::class.java) { snapshots.publish(previous, "new".toByteArray(), false) }
        assertTrue(requests.none { it.startsWith("PUT") && !it.endsWith(".part") })
        corruptPut = true
        val current = snapshots.pull()
        assertThrows(IOException::class.java) { snapshots.publish(current, "new".toByteArray(), false) }
        assertEquals("other device", snapshots.pull().bytes!!.decodeToString())
        assertTrue(requests.none { it.startsWith("DELETE") && !it.endsWith(".part") })
    }

    @Test
    fun simultaneousWritersCannotPublishDifferentSuccessorsOfOneBackup() {
        files["komiho-100.zip"] = "previous"
        val original = snapshots.pull()
        val second = WebDavSnapshots(conn, "komiho", client)
        val same = second.pull()
        beforeMove = { second.publish(same, "winner".toByteArray(), encrypted = false) }
        assertThrows(WebDavSnapshots.Changed::class.java) {
            snapshots.publish(original, "late".toByteArray(), encrypted = false)
        }
        assertEquals("winner", snapshots.pull().bytes!!.decodeToString())
        assertEquals(setOf("winner", "previous"), files.values.toSet())
    }

    @Test
    fun splitGenerationAcrossPasswordSettingsNeverRotatesEitherBranch() {
        files["komiho-100.zip"] = "previous"
        val original = snapshots.pull()
        beforeMove = { snapshots.publish(original, "winner".toByteArray(), encrypted = true) }
        assertThrows(WebDavSnapshots.Changed::class.java) {
            snapshots.publish(original, "late".toByteArray(), encrypted = false)
        }
        assertThrows(WebDavSnapshots.Changed::class.java) { snapshots.pull() }
        assertEquals(setOf("winner", "late", "previous"), files.values.toSet())
    }

    @Test
    fun conditionalFallbackKeepsManualFilesWhenServerLacksMove() {
        supportsMove = false
        files["my backup.kmh"] = "manual"
        val legacy = snapshots.pull()
        assertEquals("manual", legacy.bytes!!.decodeToString())
        snapshots.publish(legacy, "new".toByteArray(), encrypted = true)
        assertEquals("new", snapshots.pull().bytes!!.decodeToString())
        assertEquals(setOf("manual", "new"), files.values.toSet())
    }

    @Test
    fun unknownRemoteFormatsCannotBeSilentlyReexported() {
        for (envelope in listOf(
            KomihoBackup.BackupEnvelope(format = "other", data = "{}"),
            KomihoBackup.BackupEnvelope(version = 2, data = "{}"),
        )) {
            assertThrows(KomihoBackup.UnsupportedFormat::class.java) {
                KomihoBackup.decodePayload(Json.encodeToString(envelope))
            }
        }
    }

    @Test
    fun excludedSmbContentCannotBePushedAwayAndIsNotImportedByRestore() {
        val urls = listOf("smb://s/series", "webdav://d/https://fixture.invalid/books", "115://a/series")
        val remote = BackupPayload(
            localMangas = urls.map { KomihoBackup.BkManga(1, it, "Series") },
            localChapters = urls.map { KomihoBackup.BkChapter(it, "$it/1", "One") },
            localHistory = urls.map { KomihoBackup.BkHistory(it, "$it/1") },
            localBookmarks = urls.map { KomihoBackup.BkBookmark(it, "$it/1", 1, 2) },
            categoryLinks = urls.map { KomihoBackup.BkCategoryLink(it, 1) },
        )
        val selected = KomihoSync.DEFAULT_CONTENT - KomihoSync.CONTENT_SMB_HISTORY
        val blocked = KomihoBackup.syncPlan(remote, true, selected)
        assertEquals(SyncProblem.CONTENT_MISMATCH, blocked.problem)
        assertNull(blocked.restore)
        val restored = KomihoBackup.syncPlan(remote, false, selected).restore!!
        assertEquals(remote.localMangas.drop(1), restored.localMangas)
        assertEquals(remote.localChapters.drop(1), restored.localChapters)
        assertEquals(remote.localHistory.drop(1), restored.localHistory)
        assertEquals(remote.localBookmarks.drop(1), restored.localBookmarks)
        assertEquals(remote.categoryLinks.drop(1), restored.categoryLinks)
        assertEquals(remote, KomihoBackup.syncPlan(remote, true, KomihoSync.DEFAULT_CONTENT).restore)
    }

    @Test
    fun oldSnapshotsWithDeselectedSettingsOrHistoryStillBlockDestructivePushes() {
        val remote = listOf(
            BackupPayload(localBookmarks = listOf(KomihoBackup.BkBookmark("dir", "webdav:https://example", 1, 2))),
            BackupPayload(localHistory = listOf(KomihoBackup.BkHistory("dir", "115://a/1"))),
            BackupPayload(sourceVisibility = KomihoBackup.SourceVisibilityBackup(emptyList(), listOf("local"))),
            BackupPayload(hudProfiles = mapOf("profile" to "custom")),
            BackupPayload(readerTitleUseMetadata = false),
            BackupPayload(komgaPrefs = listOf(KomihoBackup.PrefEntry(KomgaPreferences.KEY_THEME_MODE, 0, "dark"))),
        )
        remote.forEach {
            val plan = KomihoBackup.syncPlan(it, true, setOf(KomihoSync.CONTENT_SMB_HISTORY))
            assertEquals(SyncProblem.CONTENT_MISMATCH, plan.problem)
        }
    }

    @Test
    fun historySkippedByAccountIsolationCannotBeOverwrittenOnWebDav() {
        val login = KomihoBackup.SmbStored("s", "NAS", "nas", 445, "books", "", "", "user", "sealed")
        val remote = BackupPayload(localHistory = listOf(KomihoBackup.BkHistory("dir", "smb://s/books/1")))
        val plan = KomihoBackup.syncPlan(remote, true, KomihoSync.DEFAULT_CONTENT, listOf(login))
        assertEquals(SyncProblem.ACCOUNT_CONFLICT, plan.problem)
        assertNull(plan.restore)
    }
}
