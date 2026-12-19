package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.cloud115.Cloud115Connection
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.smb.SmbConnection
import app.mihonsy.komga.data.webdav.WebDavConnection
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class DashboardHistorySourcesTest {
    private val root = WebDavConnection("root", "", "https://dav.example/books", "", "")
    private val nested = root.copy(id = "nested", baseUrl = root.baseUrl + "/series")
    private val nas = SmbConnection("nas", "", "storage.example", share = "books")
    private val cloud = Cloud115Connection("cloud", "", userId = "42", refreshTokenEnc = "")

    @Test
    fun skipHistoryQueryWhenTheEntireSourceGroupIsHidden() = kotlinx.coroutines.runBlocking {
        val rows = recentHistoryByOwner<String>(
            mapOf("hidden" to 0), load = { error("unexpected query") }, owner = { it }, book = { it },
        )
        assertEquals(emptyMap<String, List<String>>(), rows)
    }

    @Test
    fun preserveNewestDistinctBookPerAccountAndStopWhenVisibleLimitsAreReached() = kotlinx.coroutines.runBlocking {
        val history = listOf("x/1", "a/1/new", "a/1/old", "a/2", "a/3", "b/1", "tail")
        var scans = 0
        val rows = recentHistoryByOwner(
            mapOf("a" to 2, "b" to 1),
            load = { history },
            owner = { scans++; it.substringBefore('/') },
            book = { it.substringAfter('/').substringBefore('/') },
        )
        assertEquals(mapOf("a" to listOf("a/1/new", "a/2"), "b" to listOf("b/1")), rows)
        assertEquals(6, scans)
    }

    @Test
    fun onlyReadsEachUsedStoreOncePerScanAndSeesRemovedAccountsOnRefresh() {
        var davReads = 0
        var smbReads = 0
        var cloudReads = 0
        var shares = listOf(nas)
        fun scan() = DashboardHistorySources(
            emptyList(),
            loadWebDav = { listOf(root).also { davReads++ } },
            loadSmb = { shares.also { smbReads++ } },
            loadCloud115 = { listOf(cloud).also { cloudReads++ } },
        )
        val first = scan()
        assertEquals("local", first.fileSource("series/book.cbz"))
        assertEquals(listOf(0, 0, 0), listOf(davReads, smbReads, cloudReads))
        repeat(200) { n ->
            assertEquals("smb:nas", first.fileSource("smb://nas/$n.cbz"))
            assertEquals("webdav:root", first.fileSource("webdav://root/https://dav.example/books/$n.cbz"))
            assertEquals("115:cloud", first.fileSource("115://42/0/code/$n.cbz"))
        }
        shares = emptyList()
        assertEquals("smb:nas", first.fileSource("smb://nas/last.cbz"))
        assertEquals(listOf(1, 1, 1), listOf(davReads, smbReads, cloudReads))
        val refreshed = scan()
        repeat(10) { assertNull(refreshed.fileSource("smb://nas/$it.cbz")) }
        assertEquals(listOf(1, 2, 1), listOf(davReads, smbReads, cloudReads))
    }

    @Test
    fun matchesCurrentAndLegacyIdsWithoutMovingMissingRemoteBooksToLocal() {
        val sources = DashboardHistorySources(
            emptyList(),
            loadWebDav = { listOf(root, nested) },
            loadSmb = { listOf(nas) },
            loadCloud115 = { listOf(cloud.copy(id = "other", userId = "1"), cloud) },
        )
        val full = "https://dav.example/books/series/1.cbz"
        assertEquals("webdav:root", sources.fileSource("webdav://root/$full"))
        assertNull(sources.fileSource("webdav://old/$full"))
        assertEquals("webdav:nested", sources.fileSource("webdav:$full"))
        assertNull(sources.fileSource("webdav://old/https://dav.example./books/series/1.cbz"))
        assertEquals("webdav:nested", sources.fileSource("webdav:https://dav.example./books/series/1.cbz"))
        assertEquals("webdav:root", sources.fileSource("webdav:https://dav.example./books/1.cbz"))
        assertNull(sources.fileSource("webdav:https://dav.example/bookshelf/1.cbz"))
        assertNull(sources.fileSource("webdav://old/https://dav.example/bookshelf/1.cbz"))
        assertNull(sources.fileSource("webdav:https://removed.example/1.cbz"))
        assertNull(sources.fileSource("smb://removed/1.cbz"))
        assertEquals("115:cloud", sources.fileSource("115://42/0/code/book.cbz"))
        assertEquals("115:cloud", sources.fileSource("115://cloud/0/code/book.cbz"))
        assertNull(sources.fileSource("115://retired/0/code/book.cbz"))
    }

    @Test
    fun unscopedKomgaBooksOnlyBelongToASingleAccount() {
        val account = KomgaConnection(id = "a", baseUrl = "https://books.example")
        fun scan(vararg accounts: KomgaConnection) = DashboardHistorySources(
            accounts.toList(), { emptyList() }, { emptyList() }, { emptyList() },
        )
        assertNull(scan().komgaScope("old"))
        val single = scan(account)
        val scope = account.readerScope()
        repeat(20) { assertEquals(scope, single.komgaScope("old-$it")) }
        val multiple = scan(account, account.copy(id = "b"))
        assertNull(multiple.komgaScope("old"))
        assertEquals(scope, multiple.komgaScope("$scope/old"))
    }
}
