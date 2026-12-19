package app.mihonsy.komga.data.webdav

import mihon.core.common.archive.WebDavRandomAccessSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebDavCoverScopeTest {
    private val owner = WebDavConnection("one", "Test", "https://books.invalid/dav", "reader", "")
    private val url = "https://books.invalid/dav/Book%201.cbz"

    @Test fun coverAndReaderShareTheResolvedConnectionButNeverAnUnownedCover() {
        val name = requireNotNull(WebDavCoverCache.coverName(owner, url))
        assertTrue(name.matches(Regex("v3-[0-9a-f]{64}\\.jpg")))
        WebDavRandomAccessSource(url, owner.id, owner.user).use { source ->
            assertEquals("v3-${source.cacheKey}.jpg", name)
        }
        assertEquals(name, WebDavCoverCache.coverName(owner.copy(name = "Renamed"), url.replace("%20", " ")))
        assertNotEquals(name, WebDavCoverCache.coverName(owner.copy(id = "two"), url))
        assertNotEquals(name, WebDavCoverCache.coverName(owner.copy(user = "other"), url))
        assertNull(WebDavCoverCache.coverName(owner.copy(id = ""), url))
        assertNull(WebDavCoverCache.coverName(owner, url.replace("/dav/", "/dav-other/")))
    }

    @Test fun missingIdCannotUseAnotherOwnersCoverEvenWithOnlyOneRemainingConnection() {
        val chapter = WebDavConnectionStore.toChapterUrl("retired", url)
        val other = owner.copy(id = "two")
        assertNull(WebDavConnectionStore.matchIn(listOf(owner), chapter))
        val match = requireNotNull(WebDavConnectionStore.matchIn(listOf(owner), "webdav:$url"))
        assertEquals(WebDavCoverCache.coverName(owner, url), WebDavCoverCache.coverName(match, url))
        assertNull(WebDavConnectionStore.matchIn(listOf(owner, other), chapter))
        assertNull(WebDavConnectionStore.matchIn(listOf(owner, other), "webdav:$url"))
    }

    @Test fun retainingPasswordAndProgressRequiresTheSameLoginAndOrigin() {
        assertTrue(owner.canEditInPlace("https://BOOKS.INVALID.:443/other", " reader "))
        listOf("http://books.invalid/dav", "https://books.invalid:8080/dav", "https://other.invalid/dav",
            "https://reader@books.invalid/dav", "not a server").forEach {
            assertEquals(false, owner.canEditInPlace(it, "reader"))
        }
        assertEquals(false, owner.canEditInPlace(url, "Reader"))
        assertEquals(false, owner.canEditInPlace(url, ""))
    }

    @Test fun onlyARestoredPlaceholderAllowsBindingANewLoginAtTheSameRoot() {
        val guest = owner.copy(user = "")
        val restored = guest.copy(awaitsLogin = true)
        assertEquals(false, guest.canEditInPlace(guest.baseUrl, "reader"))
        assertTrue(restored.canEditInPlace("https://books.invalid:443/dav/", "reader"))
        assertEquals(false, restored.canEditInPlace("https://books.invalid/dav/sub", "reader"))
        assertEquals(false, restored.canEditInPlace("https://other.invalid/dav", "reader"))
        assertEquals(false, restored.copy(passEnc = "old").canEditInPlace(restored.baseUrl, "reader"))
    }
}
