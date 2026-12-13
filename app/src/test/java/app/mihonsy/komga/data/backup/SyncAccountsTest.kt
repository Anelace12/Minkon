package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaAuthType
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
import app.mihonsy.komga.data.cloud115.Cloud115SyncConn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

class SyncAccountsTest {
    private val local = KomgaConnection("a", "Home", "https://fixture.invalid", apiKey = "home")
    private val other = local.copy(id = "b", apiKey = "other")

    @Test
    fun encryptedKomgaSyncKeepsLocalOnlyConnectionsAndIsolatesCollidingApiKeys() {
        val remote = local.copy(apiKey = "remote")
        val ids = mutableMapOf<String, String>()
        val first = KomihoBackup.mergeSyncKomga(listOf(local, other), listOf(remote), ids)
        assertNotEquals(local.id, ids.getValue("a"))
        assertEquals(listOf(local, other, remote.copy(id = ids.getValue("a"))), first)
        assertEquals(first, KomihoBackup.mergeSyncKomga(first, listOf(remote), mutableMapOf()))
        assertEquals(first, KomihoBackup.mergeSyncKomga(first, emptyList(), mutableMapOf()))
    }

    @Test
    fun sameBasicLoginKeepsLocalPasswordAndAnotherUserGetsANewSource() {
        val original = local.copy(authType = KomgaAuthType.BASIC, apiKey = "", username = "alice", password = "new")
        val stale = original.copy(password = "old")
        val first = KomihoBackup.mergeSyncKomga(listOf(original), listOf(stale), mutableMapOf())
        assertEquals(listOf(original), first)
        val otherUser = original.copy(username = "bob")
        val next = KomihoBackup.mergeSyncKomga(first, listOf(otherUser), mutableMapOf())
        assertEquals(original, next.first())
        assertEquals("bob", next.last().username)
        assertNotEquals(original.id, next.last().id)
    }

    @Test
    fun syncKeepsLocalNasCredentialsAndDoesNotConflatePasswordOnlyAccounts() {
        val dav = KomihoBackup.WebDavStored("a", "Web", "https://fixture.invalid", "user", "new")
        val smb = KomihoBackup.SmbStored("s", "NAS", "nas", 445, "share", "", "", "user", "new")
        fun web(item: KomihoBackup.WebDavStored) = KomihoBackup.mergeWebDavConnections(
            listOf(item), listOf(item.copy(passEnc = "old")), false, mutableMapOf(), syncing = true,
        )
        fun share(item: KomihoBackup.SmbStored) = KomihoBackup.mergeSmbConnections(
            listOf(item), listOf(item.copy(passEnc = "old")), false, mutableMapOf(), syncing = true,
        )
        assertEquals(listOf(dav), web(dav))
        assertEquals(listOf(smb), share(smb))
        assertEquals(2, web(dav.copy(user = "")).size)
        assertEquals(2, share(smb.copy(user = "")).size)
    }

    @Test
    fun restoreWithoutCloudSourcesSkipsThePreferenceStore() {
        assertEquals(emptyMap<String, String>(), Cloud115ConnectionStore.mergeFromSync(emptyList()))
    }

    @Test
    fun localFileImportChecksAllCloudOwnersBeforeWritingAndRemapsRetriesWithoutChangingTokens() {
        val raw = """[{"id":"a","name":"Local","userId":"11","refreshTokenEnc":"sealed","accessToken":"short"}]"""
        val connections = InMemoryPreference("cloud", raw, "[]")
        val alias = Cloud115SyncConn("b", "Renamed", "11", "42")
        for (owner in listOf("22", "")) {
            val conflict = alias.copy(id = "a", userId = owner)
            assertNull(Cloud115ConnectionStore.mergeFromSync(listOf(alias, conflict), connections))
            assertEquals(raw, connections.get())
        }
        val ids = mapOf("b" to "a")
        assertEquals(ids, Cloud115ConnectionStore.mergeFromSync(listOf(alias), connections))
        val restored = connections.get()
        val row = Json.parseToJsonElement(restored).jsonArray.single().jsonObject
        assertEquals("a", row.getValue("id").jsonPrimitive.content)
        assertEquals("11", row.getValue("userId").jsonPrimitive.content)
        assertEquals("42", row.getValue("rootCid").jsonPrimitive.content)
        assertEquals("sealed", row.getValue("refreshTokenEnc").jsonPrimitive.content)
        assertEquals("short", row.getValue("accessToken").jsonPrimitive.content)
        assertEquals(ids, Cloud115ConnectionStore.mergeFromSync(listOf(alias), connections))
        assertEquals(restored, connections.get())
    }

    @Test
    fun cloudAccountCollisionStopsSyncBeforeAnExistingTokenCanBeReassigned() {
        val original = Cloud115SyncConn("a", "Cloud", "11")
        fun plan(incoming: Cloud115SyncConn) = KomihoBackup.syncPlan(
            KomihoBackup.BackupPayload(cloud115Connections = listOf(incoming)),
            push = true, content = KomihoSync.DEFAULT_CONTENT, cloud = listOf(original),
        )
        assertEquals(SyncProblem.ACCOUNT_CONFLICT, plan(original.copy(userId = "22")).problem)
        assertEquals(SyncProblem.ACCOUNT_CONFLICT, plan(original.copy(userId = "")).problem)
        assertNull(plan(original.copy(id = "b")).problem)
        assertEquals("115:a", KomihoBackup.SourceRemap(emptyMap(), emptyMap(), cloud = mapOf("b" to "a")).source("115:b"))
    }
}
