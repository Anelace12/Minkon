package app.mihonsy.komga.data.smb

import android.content.Context
import app.mihonsy.komga.data.smb.SmbConnectionStore.StoredConnection
import eu.kanade.tachiyomi.data.coil.SmbCoverData
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class SmbAccountScopeTest {
    private val stored = StoredConnection("first", "Home", "nas", 445, "share", "Books", "domain", "alice", "original")
    private val owner = stored.toPublic()
    private val form = SmbConnectionStore.temp("Changed", " NAS ", 445, "/SHARE/", "Books", "DOMAIN", " alice ", "")
    private val path = "Books/1.cbz"

    @Test
    fun changedIdentitiesNeverReuseAPasswordOrReplaceTheOriginalProfile() {
        for (other in listOf(
            form.copy(host = "elsewhere"), form.copy(port = 1445), form.copy(share = "other"),
            form.copy(domain = "other"), form.copy(user = "bob"), form.copy(user = ""),
        )) {
            assertFalse(owner.canEditInPlace(other))
            assertEquals("", SmbConnectionStore.testPassword(owner, other))
            assertEquals("new", SmbConnectionStore.testPassword(owner, other.copy(passEnc = "new")))
            val profiles = mutableListOf(stored)
            val saved = requireNotNull(SmbConnectionStore.applyEdit(profiles, owner, other))
            assertNotEquals(stored.id, saved.id)
            assertEquals("", saved.passEnc)
            assertEquals(listOf(stored, saved), profiles)
        }
    }

    @Test
    fun sameLoginCanRenameOrChangeTheStartingFolderWithoutLosingHistory() {
        val profiles = mutableListOf(stored)
        val renamed = form.copy(path = "Other")
        assertTrue(owner.canEditInPlace(renamed))
        assertEquals("original", SmbConnectionStore.testPassword(owner, renamed))
        assertEquals("new", SmbConnectionStore.testPassword(owner, renamed.copy(passEnc = "new")))
        val saved = requireNotNull(SmbConnectionStore.applyEdit(profiles, owner, renamed))
        assertEquals(stored.id, saved.id)
        assertEquals("original", saved.passEnc)
        assertEquals("Other", saved.path)
        assertEquals(listOf(saved), profiles)
        val rotated = saved.edited(saved.name, saved.host, saved.port, saved.share, saved.path, saved.domain, saved.user, "new")
        assertEquals(saved.id, rotated.id)
        assertEquals("new", rotated.passEnc)
        assertNull(SmbConnectionStore.applyEdit(profiles, owner, form))
        assertEquals(listOf(saved), profiles)
    }

    @Test
    fun archiveAndBrowseCoverKeysSeparateAccountsEvenForIdenticalMetadata() {
        fun cover(conn: SmbConnection) = SmbCoverData(conn, path, 1234, false)
        val key = owner.cacheKey(path)
        assertTrue(key.matches(Regex("[a-f0-9]{64}")))
        SmbRandomAccessSource(owner, "ignored", path).use { source ->
            assertEquals(key, source.cacheKey)
            assertNull(source.pageCacheKey)
        }
        val renamed = owner.copy(name = "Other", passEnc = "rotated")
        assertEquals(key, renamed.cacheKey(path))
        assertEquals(cover(owner).cacheKey, cover(renamed).cacheKey)
        assertNotEquals(cover(owner).cacheKey, cover(owner).copy(lastModified = 1235).cacheKey)
        assertNotEquals(key, owner.cacheKey("Books/2.cbz"))
        for (other in listOf(
            owner.copy(id = "second"), owner.copy(user = "bob"), owner.copy(domain = "office"),
            owner.copy(host = "other"), owner.copy(port = 1445), owner.copy(share = "another"),
        )) {
            assertNotEquals(key, other.cacheKey(path))
            assertNotEquals(cover(owner).cacheKey, cover(other).cacheKey)
        }
    }

    @Test
    fun historyCoversRequireBothTheChapterOwnerAndTheCurrentAccount(@TempDir root: File) {
        val context = mockk<Context> { every { filesDir } returns root }
        val chapter = SmbConnectionStore.toChapterUrl(owner.id, path)
        val dir = File(root, SmbCoverCache.DIR).apply { mkdirs() }
        val cover = File(dir, "v3-${owner.cacheKey(path)}.jpg").apply { writeBytes(byteArrayOf(1)) }
        assertEquals(cover, SmbCoverCache.existingCoverFile(context, chapter, owner))
        assertNull(SmbCoverCache.existingCoverFile(context, chapter, owner.copy(user = "bob")))
        assertNull(SmbCoverCache.existingCoverFile(context, chapter, null))
        assertNull(SmbCoverCache.existingCoverFile(context, SmbConnectionStore.toChapterUrl("other", path), owner))
    }
}
