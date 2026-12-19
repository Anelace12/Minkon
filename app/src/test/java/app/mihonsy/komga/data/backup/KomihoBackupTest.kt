package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.smb.SmbConnectionStore
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference
import java.io.ByteArrayOutputStream
import javax.crypto.AEADBadTagException
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KomihoBackupTest {
    private val smbLogin = KomihoBackup.SmbStored("a", "NAS", "nas", 445, "books", "", "", "alice", "sealed")
    private val davLogin = KomihoBackup.WebDavStored("a", "NAS", "https://nas.invalid/books", "alice", "sealed")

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
        val safe = KomihoBackup.excludeUnmappedLogins(payload, listOf(smbLogin), listOf(davLogin))
        assertEquals(payload.localMangas.takeLast(1), safe.localMangas)
        assertEquals(payload.localChapters.takeLast(1), safe.localChapters)
        assertEquals(payload.localHistory.takeLast(1), safe.localHistory)
        assertEquals(payload.localBookmarks.takeLast(1), safe.localBookmarks)
    }

    @Test
    fun encryptedHistoryOnlySkipsExistingLoginsAndStaleDavAliasesButKeepsUnrelatedRecords() {
        val directory = davLogin.baseUrl
        val urls = listOf("webdav://a/$directory/one", "webdav://old/$directory/two", "webdav:$directory/three")
        val payload = KomihoBackup.BackupPayload(
            credentialsOmitted = false,
            localMangas = listOf(directory, "smb://a/books", "smb://b/books").map { KomihoBackup.BkManga(1, it, "Books") },
            localChapters = urls.map { KomihoBackup.BkChapter(directory, it, "One") } +
                listOf("a", "b").map { KomihoBackup.BkChapter("smb://$it/books", "smb://$it/books/one", "One") },
            localHistory = urls.map { KomihoBackup.BkHistory(directory, it) },
            localBookmarks = urls.map { KomihoBackup.BkBookmark(directory, it, 1, 2) },
            categoryLinks = listOf(KomihoBackup.BkCategoryLink(directory, 1)),
            dashboard = KomihoBackup.DashboardBackup(3, mapOf("smb:a" to 1, "webdav:a" to 2, "smb:b" to 4)),
        )
        val safe = KomihoBackup.excludeUnmappedLogins(payload, listOf(smbLogin), listOf(davLogin))
        assertEquals(payload.localMangas.takeLast(1), safe.localMangas)
        assertEquals(payload.localChapters.takeLast(1), safe.localChapters)
        assertTrue(safe.localHistory.isEmpty())
        assertTrue(safe.localBookmarks.isEmpty())
        assertTrue(safe.categoryLinks.isEmpty())
        assertEquals(mapOf("smb:b" to 4), safe.dashboard?.perSource)
    }

    @Test
    fun configuredProfilesKeepHistoryBeforeIdRemappingAndProtectSharedDavDirectories() {
        val directory = davLogin.baseUrl
        val payload = KomihoBackup.BackupPayload(
            smbConnections = listOf(KomihoBackup.SmbConn("a", "NAS", "nas", 445, "books", "", "", "alice", "pw")),
            webDavConnections = listOf(KomihoBackup.WebDavConn("a", "NAS", directory, "bob", "pw")),
            localMangas = listOf(KomihoBackup.BkManga(1, directory, "Books")),
            localChapters = listOf("a", "b").map { KomihoBackup.BkChapter(directory, "webdav://$it/$directory/one", "One") },
            localHistory = listOf(KomihoBackup.BkHistory("smb://a/books", "smb://a/books/one")),
            categoryLinks = listOf(KomihoBackup.BkCategoryLink(directory, 1)),
        )
        val safe = KomihoBackup.excludeUnmappedLogins(payload, listOf(smbLogin), listOf(davLogin, davLogin.copy(id = "b")))
        assertEquals(payload.localMangas, safe.localMangas)
        assertEquals(payload.localChapters.take(1), safe.localChapters)
        assertEquals(payload.localHistory, safe.localHistory)
        assertEquals(payload.categoryLinks, safe.categoryLinks)
    }

    @Test
    fun redactedDavImportIsolatesHistoryFromLocalLoginEvenAtTheSameUrl() {
        val local = KomihoBackup.WebDavStored("a", "Personal", "https://nas.invalid/Books", "bob", "sealed")
        val incoming = local.copy(name = "Backup", user = "", passEnc = "", insecureTls = true)
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeWebDavConnections(listOf(local), listOf(incoming), true, ids)
        val isolated = incoming.copy(id = ids.getValue("a"), awaitsLogin = true)
        assertEquals(listOf(local, isolated), first)
        val again = mutableMapOf<String, String>()
        assertEquals(first, KomihoBackup.mergeWebDavConnections(first, listOf(incoming), true, again))
        assertEquals(ids, again)
        val signedIn = isolated.copy(user = "alice", awaitsLogin = false)
        val next = KomihoBackup.mergeWebDavConnections(listOf(local, signedIn), listOf(incoming), true, again)
        assertEquals(listOf(local, signedIn, incoming.copy(id = again.getValue("a"), awaitsLogin = true)), next)
    }

    @Test
    fun restoredWebDavProfileCanBindItsFirstLoginWithoutTakingOverAGuestSource() {
        val guest = davLogin.copy(user = "", passEnc = "")
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeWebDavConnections(listOf(guest), listOf(guest), true, ids)
        assertEquals(listOf(guest, guest.copy(id = ids.getValue(guest.id), awaitsLogin = true)), first)
        assertEquals(first, KomihoBackup.mergeWebDavConnections(first, listOf(guest), true, mutableMapOf()))
    }

    @Test
    fun redactedSmbImportProtectsPasswordOnlyAndUserOnlyLoginsAndKeepsAnonymousIdsStable() {
        val saved = KomihoBackup.SmbStored("a", "Backup", "nas", 445, "share", "path", "domain", "", "")
        val incoming = listOf(saved, saved.copy(id = "b"), saved.copy(id = "c"))
        val local = listOf(saved.copy(passEnc = "sealed"), saved.copy(id = "b", user = "alice"))
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeSmbConnections(local, incoming, true, ids)
        assertEquals(setOf("a", "b"), ids.keys)
        assertEquals(local + incoming.map { it.copy(id = ids[it.id] ?: it.id, awaitsLogin = true) }, first)
        val again = mutableMapOf<String, String>()
        assertEquals(first, KomihoBackup.mergeSmbConnections(first, incoming, true, again))
        assertEquals(ids, again)
    }

    @Test
    fun redactedSmbRestoresDoNotTurnAnOrdinaryGuestConnectionIntoALoginPlaceholder() {
        val guest = smbLogin.copy(user = "", passEnc = "")
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeSmbConnections(listOf(guest), listOf(guest), true, ids)
        val placeholder = guest.copy(id = ids.getValue(guest.id), awaitsLogin = true)
        assertEquals(listOf(guest, placeholder), first)
        val stored = Json.decodeFromString<List<SmbConnectionStore.StoredConnection>>(Json.encodeToString(first))
        assertFalse(stored.first().awaitsLogin)
        assertTrue(stored.last().awaitsLogin)
        assertEquals(first, KomihoBackup.mergeSmbConnections(first, listOf(guest), true, mutableMapOf()))
        assertEquals(listOf(guest), KomihoBackup.mergeSmbConnections(listOf(guest), listOf(guest), false, mutableMapOf()))
    }

    @Test
    fun encryptedReexportPreservesPendingProfilesAlongsideOrdinaryGuests() {
        val smb = smbLogin.copy(user = "", passEnc = "", awaitsLogin = true)
        val dav = davLogin.copy(user = "", passEnc = "", awaitsLogin = true)
        val payload = KomihoBackup.BackupPayload(
            smbConnections = listOf(smb.forBackup(true), smb.copy(id = "guest", awaitsLogin = false).forBackup(true)),
            webDavConnections = listOf(dav.forBackup(true), dav.copy(id = "guest", awaitsLogin = false).forBackup(true)),
        )
        val envelope = KomihoBackup.BackupEnvelope(data = Json.encodeToString(payload))
        val bytes = ByteArrayOutputStream().apply {
            KomihoBackup.writeEnvelope(Json.encodeToString(envelope), "test-only", this)
        }.toByteArray()
        val restored = KomihoBackup.decodePayload(KomihoBackup.readBackupBytes(bytes, "test-only"))
        val shares = restored.smbConnections.map { it.toStored(restored.credentialsOmitted, true) }
        val folders = restored.webDavConnections.map { it.toStored(restored.credentialsOmitted, true) }
        assertEquals(listOf(smb, smb.copy(id = "guest", awaitsLogin = false)), shares)
        assertEquals(listOf(dav, dav.copy(id = "guest", awaitsLogin = false)), folders)
        for (syncing in listOf(false, true)) {
            val ids = mutableMapOf<String, String>()
            assertEquals(shares, KomihoBackup.mergeSmbConnections(listOf(smb), shares.takeLast(1), false, ids, syncing))
            assertEquals(folders, KomihoBackup.mergeWebDavConnections(listOf(dav), folders.takeLast(1), false, ids, syncing))
            assertEquals(shares, KomihoBackup.mergeSmbConnections(shares, shares.reversed(), false, ids, syncing))
            assertEquals(folders, KomihoBackup.mergeWebDavConnections(folders, folders.reversed(), false, ids, syncing))
            assertTrue(ids.isEmpty())
        }
    }

    @Test
    fun guestWithSameIdCannotReplacePendingOrPasswordOnlySourcesDuringFileImport() {
        val guestSmb = smbLogin.copy(user = "", passEnc = "")
        val guestDav = davLogin.copy(user = "", passEnc = "")
        for (pending in listOf(true, false)) {
            val secret = if (pending) "" else "password"
            val share = guestSmb.copy(awaitsLogin = pending, passEnc = secret)
            val dav = guestDav.copy(awaitsLogin = pending, passEnc = secret)
            val ids = mutableMapOf<String, String>()
            val shares = KomihoBackup.mergeSmbConnections(listOf(share), listOf(guestSmb), false, ids)
            assertEquals(listOf(share, guestSmb.copy(id = ids.getValue("a"))), shares)
            ids.clear()
            val folders = KomihoBackup.mergeWebDavConnections(listOf(dav), listOf(guestDav), false, ids)
            assertEquals(listOf(dav, guestDav.copy(id = ids.getValue("a"))), folders)
        }
    }

    @Test
    fun legacySourcesGetOneStableLabelAndPendingSourcesDoNotBecomeItsOwner() {
        val pending = smbLogin.copy(id = "b", user = "", passEnc = "", awaitsLogin = true, origin = "from-peer")
        val shares = InMemoryPreference("smb", Json.encodeToString(listOf(smbLogin, pending)), "[]")
        val folders = InMemoryPreference("dav", Json.encodeToString(listOf(davLogin)), "[]")
        assertEquals(shares.get(), SmbConnectionStore.backupSnapshot(false, shares))
        assertEquals(folders.get(), WebDavConnectionStore.backupSnapshot(false, folders))
        val first = SmbConnectionStore.backupSnapshot(true, shares)
        val second = WebDavConnectionStore.backupSnapshot(true, folders)
        assertEquals(first, SmbConnectionStore.backupSnapshot(true, shares))
        assertEquals(second, WebDavConnectionStore.backupSnapshot(true, folders))
        val saved = Json.decodeFromString<List<SmbConnectionStore.StoredConnection>>(first)
        val dav = Json.decodeFromString<List<KomihoBackup.WebDavStored>>(second).single()
        assertTrue(saved.first().origin.isNotBlank() && dav.origin.isNotBlank())
        assertEquals(davLogin, dav.copy(origin = ""))
        assertEquals("from-peer", saved.last().origin)
        fun SmbConnectionStore.StoredConnection.rename(login: String) =
            edited("Renamed", host, port, share, path, domain, login, "")
        assertEquals(saved.first().origin, saved.first().rename("alice").origin)
        assertEquals("from-peer", saved.last().rename("").origin)
        assertEquals("", saved.last().rename("alice").origin)
    }

    @Test
    fun repeatedRedactedSyncReturnsToItsOriginWithoutCreatingAnotherSource() {
        val ownerShare = smbLogin.copy(origin = "local-share")
        val ownerFolder = davLogin.copy(origin = "local-folder")
        var shares = emptyList<KomihoBackup.SmbStored>()
        var folders = emptyList<KomihoBackup.WebDavStored>()
        repeat(3) {
            val outgoing = KomihoBackup.BackupPayload(
                credentialsOmitted = true,
                smbConnections = listOf(ownerShare.forBackup(false)),
                webDavConnections = listOf(ownerFolder.forBackup(false)),
            )
            val remote = KomihoBackup.syncPlan(outgoing, true, KomihoSync.DEFAULT_CONTENT, shares, folders).restore!!
            shares = KomihoBackup.mergeSmbConnections(
                shares, remote.smbConnections.map { it.toStored(true, false) }, true, mutableMapOf(), true,
            )
            folders = KomihoBackup.mergeWebDavConnections(
                folders, remote.webDavConnections.map { it.toStored(true, false) }, true, mutableMapOf(), true,
            )
            assertTrue(shares.single().awaitsLogin && folders.single().awaitsLogin)
            val returning = remote.copy(
                smbConnections = shares.map { it.forBackup(false) },
                webDavConnections = folders.map { it.forBackup(false) },
            )
            assertEquals(returning, KomihoBackup.syncPlan(
                returning, true, KomihoSync.DEFAULT_CONTENT, listOf(ownerShare), listOf(ownerFolder),
            ).restore)
            val ids = mutableMapOf<String, String>()
            assertEquals(listOf(ownerShare), KomihoBackup.mergeSmbConnections(listOf(ownerShare), shares, true, ids, true))
            assertEquals(listOf(ownerFolder), KomihoBackup.mergeWebDavConnections(listOf(ownerFolder), folders, true, ids, true))
            assertTrue(ids.isEmpty())
        }
        // Manual import and a different installation must never inherit the original login.
        for (syncing in listOf(false, true)) {
            val localShare = if (syncing) smbLogin.copy(origin = "other") else ownerShare
            val localFolder = if (syncing) davLogin.copy(origin = "other") else ownerFolder
            assertEquals(2, KomihoBackup.mergeSmbConnections(listOf(localShare), shares, true, mutableMapOf(), syncing).size)
            assertEquals(2, KomihoBackup.mergeWebDavConnections(listOf(localFolder), folders, true, mutableMapOf(), syncing).size)
        }
    }

    @Test
    fun redactedRoundTripAllowsSeparateOwnersUntilAnExplicitIdAndAliasCompete() {
        val outgoing = KomihoBackup.BackupPayload(
            credentialsOmitted = true,
            smbConnections = listOf(smbLogin.forBackup(false)),
            webDavConnections = listOf(davLogin.forBackup(false)),
        )
        fun push(data: KomihoBackup.BackupPayload) = KomihoBackup.syncPlan(
            data, true, KomihoSync.DEFAULT_CONTENT, listOf(smbLogin), listOf(davLogin),
        )
        val b = KomihoBackup.syncPlan(outgoing, true, KomihoSync.DEFAULT_CONTENT).restore!!
        val smb = b.smbConnections.single().toStored(true, false)
        val dav = b.webDavConnections.single().toStored(true, false)
        assertTrue(smb.awaitsLogin && dav.awaitsLogin)
        val returning = b.copy(smbConnections = listOf(smb.forBackup(false)), webDavConnections = listOf(dav.forBackup(false)))
        assertEquals(returning, push(returning).restore)
        val shares = KomihoBackup.mergeSmbConnections(listOf(smbLogin), listOf(smb), true, mutableMapOf(), true)
        val folders = KomihoBackup.mergeWebDavConnections(listOf(davLogin), listOf(dav), true, mutableMapOf(), true)
        assertEquals(shares, KomihoBackup.mergeSmbConnections(shares, listOf(smb), true, mutableMapOf(), true))
        assertEquals(folders, KomihoBackup.mergeWebDavConnections(folders, listOf(dav), true, mutableMapOf(), true))
        val bothSmb = returning.copy(smbConnections = shares.map { it.forBackup(false) })
        val bothDav = returning.copy(webDavConnections = folders.map { it.forBackup(false) })
        assertEquals(SyncProblem.ACCOUNT_CONFLICT, push(bothSmb).problem)
        assertEquals(SyncProblem.ACCOUNT_CONFLICT, push(bothDav).problem)
        val ids = mutableMapOf<String, String>()
        val restoredSmb = KomihoBackup.mergeSmbConnections(shares, bothSmb.smbConnections.map { it.toStored(true, false) }, true, ids)
        assertEquals(3, restoredSmb.size)
        assertFalse(ids.getValue("a") == shares.last().id)
        ids.clear()
        val restoredDav = KomihoBackup.mergeWebDavConnections(folders, bothDav.webDavConnections.map { it.toStored(true, false) }, true, ids)
        assertEquals(3, restoredDav.size)
        assertFalse(ids.getValue("a") == folders.last().id)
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
