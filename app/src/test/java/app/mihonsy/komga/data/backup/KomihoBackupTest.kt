package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaConnection
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KomihoBackupTest {
    @Test
    fun historyOnlyBackupCannotWriteIntoAnUnverifiedLogin() {
        val urls = listOf("webdav://a/https://nas.invalid/books", "smb://a/books", "115://a/books")
        val payload = KomihoBackup.BackupPayload(
            credentialsOmitted = true,
            localMangas = urls.map { KomihoBackup.BkManga(1, it, "Books") },
            localChapters = urls.map { KomihoBackup.BkChapter(it, "$it/one", "One") },
            localHistory = urls.map { KomihoBackup.BkHistory(it, "$it/one") },
            localBookmarks = urls.map { KomihoBackup.BkBookmark(it, "$it/one", 1, 2) },
        )
        val safe = KomihoBackup.excludeUnmappedLogins(payload, setOf("a"), setOf("a"))
        assertEquals(payload.localMangas.takeLast(1), safe.localMangas)
        assertEquals(payload.localChapters.takeLast(1), safe.localChapters)
        assertEquals(payload.localHistory.takeLast(1), safe.localHistory)
        assertEquals(payload.localBookmarks.takeLast(1), safe.localBookmarks)
    }

    @Test
    fun redactedDavImportIsolatesHistoryFromLocalLoginEvenAtTheSameUrl() {
        val local = KomihoBackup.WebDavStored("a", "Personal", "https://nas.invalid/Books", "bob", "sealed")
        val incoming = local.copy(name = "Backup", user = "", passEnc = "", insecureTls = true)
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeWebDavConnections(listOf(local), listOf(incoming), true, ids)
        val isolated = incoming.copy(id = ids.getValue("a"))
        assertEquals(listOf(local, isolated), first)
        val again = mutableMapOf<String, String>()
        assertEquals(first, KomihoBackup.mergeWebDavConnections(first, listOf(incoming), true, again))
        assertEquals(ids, again)
        val signedIn = isolated.copy(user = "alice")
        val next = KomihoBackup.mergeWebDavConnections(listOf(local, signedIn), listOf(incoming), true, again)
        assertEquals(listOf(local, signedIn, incoming.copy(id = again.getValue("a"))), next)
    }

    @Test
    fun redactedSmbImportProtectsPasswordOnlyAndUserOnlyLoginsAndKeepsAnonymousIdsStable() {
        val saved = KomihoBackup.SmbStored("a", "Backup", "nas", 445, "share", "path", "domain", "", "")
        val incoming = listOf(saved, saved.copy(id = "b"), saved.copy(id = "c"))
        val local = listOf(saved.copy(passEnc = "sealed"), saved.copy(id = "b", user = "alice"))
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeSmbConnections(local, incoming, true, ids)
        assertEquals(setOf("a", "b"), ids.keys)
        assertEquals(local + incoming.map { it.copy(id = ids[it.id] ?: it.id) }, first)
        val again = mutableMapOf<String, String>()
        assertEquals(first, KomihoBackup.mergeSmbConnections(first, incoming, true, again))
        assertEquals(ids, again)
    }

    @Test
    fun collisionMovesOnlyTheIncomingAccountsSettingsAndKeepsPrivateLocalSourcesHidden() {
        val ids = KomihoBackup.SourceRemap(mapOf("a" to "disk"), mapOf("a" to "bob", "alias" to "a"))
        val incoming = KomihoBackup.SourceVisibilityBackup(
            listOf("webdav:a", "smb:a"), listOf("webdav:a", "local", "smb:a", "webdav:alias"),
        )
        val result = ids.visibility(incoming, setOf("webdav:a", "smb:private"), setOf("webdav:bob", "smb:disk", "webdav:a"))
        assertEquals(setOf("webdav:bob", "smb:disk", "smb:private"), result.hidden.toSet())
        assertEquals(listOf("webdav:bob", "local", "smb:disk", "webdav:a"), result.order)
        val dash = KomihoBackup.DashboardBackup(3, mapOf("webdav:a" to 0, "smb:a" to 4, "komga:a" to 1))
        assertEquals(mapOf("webdav:bob" to 0, "smb:disk" to 4, "komga:a" to 1), ids.dashboard(dash).perSource)
    }

    @Test
    fun webDavRestoreKeepsDifferentAccountsAndCaseSensitivePathsSeparateAcrossImports() {
        val local = KomihoBackup.WebDavStored("a", "NAS", "https://nas.invalid/Books", "alice", "a")
        val other = local.copy(user = "bob", passEnc = "b")
        val lower = local.copy(id = "lower", baseUrl = "https://nas.invalid/books")
        val same = local.copy(id = "alias", baseUrl = "https://NAS.invalid/Books/", passEnc = "updated")
        val incoming = listOf(other, lower, same)
        val remap = mutableMapOf<String, String>()
        val result = KomihoBackup.mergeWebDavConnections(listOf(local), incoming, false, remap)
        assertEquals(3, result.size)
        assertEquals(local.id, remap[same.id])
        assertEquals(same.copy(id = local.id), result.single { it.id == local.id })
        assertEquals(other.copy(id = remap.getValue(other.id)), result.single { it.user == other.user })
        assertTrue(lower in result)
        val again = mutableMapOf<String, String>()
        assertEquals(result, KomihoBackup.mergeWebDavConnections(result, incoming, false, again))
        assertEquals(remap, again)
    }

    @Test
    fun passwordlessBackupKeepsTheSourceAndOmitsItsLogin() {
        val source = KomgaConnection(id = "a", baseUrl = "https://library.invalid", apiKey = "example", username = "reader", password = "example")
        val entry = KomihoBackup.PrefEntry("connections", 0, Json.encodeToString(listOf(source)))
        val exported = KomihoBackup.exportKomgaConnections(listOf(entry), includeCredentials = false)
        val bytes = ByteArrayOutputStream().apply { KomihoBackup.writeEnvelope(exported.single().v, null, this) }.toByteArray()
        assertFalse(KomihoBackup.isEncrypted(bytes))
        val restored = Json.decodeFromString<List<KomgaConnection>>(KomihoBackup.readBackupBytes(bytes, null))
        assertEquals(listOf(source.copy(apiKey = "", username = "", password = "")), restored)
    }

    @Test
    fun encryptedContainerRequiresTheMatchingPassword() {
        val data = "reader settings"
        val bytes = ByteArrayOutputStream().apply { KomihoBackup.writeEnvelope(data, "test-password", this) }.toByteArray()
        assertTrue(KomihoBackup.isEncrypted(bytes))
        assertEquals(data, KomihoBackup.readBackupBytes(bytes, "test-password"))
        assertThrows(AEADBadTagException::class.java) { KomihoBackup.readBackupBytes(bytes, "wrong-password") }
    }
}
