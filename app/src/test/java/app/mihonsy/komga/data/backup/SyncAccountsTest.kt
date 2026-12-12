package app.mihonsy.komga.data.backup

import app.mihonsy.komga.data.KomgaAuthType
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.cloud115.Cloud115SyncConn
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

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
