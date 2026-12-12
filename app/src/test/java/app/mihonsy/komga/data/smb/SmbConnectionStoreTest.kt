package app.mihonsy.komga.data.smb

import app.mihonsy.komga.data.smb.SmbConnectionStore.StoredConnection
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SmbConnectionStoreTest {
    private val restored = StoredConnection(
        "restored", "Library", "nas", 445, "Share", "Books", "home", "", "", awaitsLogin = true,
    )

    private fun StoredConnection.login(account: String) =
        edited(name, host, port, share, path, domain, account, "encrypted")

    @Test
    fun restoredLoginKeepsChapterUrlsOnlyForTheFirstAccount() {
        val renamed = restored.edited("New name", "NAS", 445, "/share/", "/Books/", "HOME", "", "")
        val saved = Json.decodeFromString<StoredConnection>(Json.encodeToString(renamed))
        assertTrue(saved.awaitsLogin)
        val signedIn = saved.login(" alice ")
        val url = SmbConnectionStore.toChapterUrl(restored.id, "Books/one.cbz")
        assertEquals(SmbConnectionStore.extractConnId(url), signedIn.id)
        assertEquals("alice", signedIn.user)
        assertFalse(signedIn.awaitsLogin)
        assertEquals(signedIn.id, signedIn.login("alice").id)
        assertNotEquals(signedIn.id, signedIn.login("bob").id)
        assertNotEquals(signedIn.id, signedIn.login("").id)
    }

    @Test
    fun guestAndExistingCredentialsCannotClaimTheException() {
        val guest = Json.decodeFromString<StoredConnection>(
            """{"id":"guest","name":"NAS","host":"nas","port":445,"share":"Share","path":"Books","domain":"home","user":"","passEnc":""}""",
        )
        assertFalse(guest.awaitsLogin)
        assertNotEquals(guest.id, guest.login("alice").id)
        assertNotEquals(restored.id, restored.copy(passEnc = "existing").login("alice").id)
        assertNotEquals(restored.id, restored.copy(user = "bob").login("alice").id)
    }

    @Test
    fun restoredLoginCannotMoveHistoryToAnotherEndpoint() {
        for (changed in listOf(
            restored.copy(host = "other"),
            restored.copy(port = 1445),
            restored.copy(share = "Other"),
            restored.copy(path = "books"),
            restored.copy(domain = "other"),
        )) {
            val next = restored.edited(
                changed.name, changed.host, changed.port, changed.share, changed.path, changed.domain, "alice", "",
            )
            assertNotEquals(restored.id, next.id)
            assertFalse(next.awaitsLogin)
        }
    }
}
