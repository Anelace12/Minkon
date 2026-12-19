package app.mihonsy.komga.data.webdav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class WebDavConnectionStoreTest {

    private data class Conn(val id: String, val baseUrl: String)

    @Test
    fun loosePagesAtTheRootRetainTheirSeriesButNeverEnumerateOutsideOrBelowIt() {
        listOf("https://example.org", "https://example.org/books", "https://example.org/dav/books").forEach { base ->
            val series = WebDavPaths.imageSeries(base, "$base/")
            val oldKey = if (base.endsWith("/dav/books")) "https://example.org/dav" else base
            assertEquals(oldKey, series.databaseUrl)
            assertNull(series.siblingsUrl)
            val root = WebDavConnectionStore.ReaderRoot("one", base)
            val selected = "webdav://one/$base/"
            val accepts = WebDavConnectionStore.readerScope(selected, listOf(root))
            assertEquals(listOf(selected), listOf(selected, "${selected}01/", "${selected}demo.cbz").filter(accepts))
        }
        val parent = "https://example.org/dav/books/series+1"
        val series = WebDavPaths.imageSeries("https://example.org/dav/books", "$parent/03/")
        assertEquals(parent, series.databaseUrl)
        assertEquals(parent, series.siblingsUrl)
    }

    @Test
    fun readingAndDuplicateUpdatesStayWithinOneAccountAndOneKindOfVolume() {
        val root = "https://example.org/dav"
        val accounts = listOf("a", "b").map { WebDavConnectionStore.ReaderRoot(it, root) }
        val base = "webdav://a/$root/comics/"
        val urls = listOf(
            "${base}1.cbz", "${base}2.cbz", "${base}1/", "${base}2/", "${base}1/2.cbz",
            "webdav://b/$root/comics/3.cbz", "webdav://b/$root/comics/4/", "webdav:$root/comics/1.cbz",
            "webdav://a/$root/comics2/3.cbz", "smb://a/share/comics/3.cbz",
        )
        fun group(index: Int) = urls.filter(WebDavConnectionStore.readerScope(urls[index], accounts))
        assertEquals(urls.take(2), group(0))
        assertEquals(urls.slice(2..3), group(2))
        assertEquals(listOf(urls[5]), group(5))
        assertEquals(listOf(urls[7]), group(7))
        assertEquals(listOf(urls[0]), urls.filter(WebDavConnectionStore.readerScope(urls[0], emptyList())))
    }

    @Test
    fun legacyAccountsCanReadSiblingsButADeletedAccountCannotUseAnotherLogin() {
        val root = "https://example.org/dav"
        val accounts = listOf(WebDavConnectionStore.ReaderRoot("current", root))
        val urls = listOf("webdav:", "webdav://obsolete/", "webdav://current/").flatMap { prefix ->
            listOf("$prefix$root/1.cbz", "$prefix$root/2.cbz")
        }
        urls.chunked(2).forEachIndexed { index, pair ->
            val expected = if (index == 1) pair.take(1) else pair
            assertEquals(expected, urls.filter(WebDavConnectionStore.readerScope(pair.first(), accounts)))
        }
    }

    @Test
    fun pickConnMatchesByIdThenLongestBoundarySafeBaseUrlWithoutWrongHostFallback() {
        val conns = listOf(
            Conn("c1", "https://nas.example/manga"),
            Conn("c2", "https://nas.example/manga/special/"),
            Conn("c3", "https://other.example/dav"),
        )

        assertEquals(
            "c1",
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav://c1/https://nas.example/manga/special/vol1.cbz",
            )?.id,
        )

        // A stored ID alone cannot authorize a URL, even when another account owns the path.
        listOf(
            "https://other.example/arbitrary.cbz",
            "https://other.example/dav/book.cbz",
            "https://nas.example/manga2/book.cbz",
            "http://nas.example/manga/1.cbz",
            "https://nas.example:7443/manga/1.cbz",
            "https://nas.example/manga/%2e%2e/1.cbz",
        ).forEach { url ->
            assertNull(WebDavConnectionStore.pickConn(conns, { it.id }, { it.baseUrl }, "webdav://c1/$url"))
        }

        assertEquals(
            "c2",
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav:https://nas.example/manga/special/vol1.cbz",
            )?.id,
        )

        // Must respect '/' boundary and NOT fall back to c1 for '/manga2/...'.
        assertNull(
            WebDavConnectionStore.pickConn(
                conns,
                { it.id },
                { it.baseUrl },
                "webdav:https://nas.example/manga2/vol1.cbz",
            ),
        )

        assertNull(
            WebDavConnectionStore.pickConn(
                emptyList<Conn>(),
                { it.id },
                { it.baseUrl },
                "webdav://c1/https://nas.example/manga/vol1.cbz",
            ),
        )
    }

    @Test
    fun oldIdsCannotSelectBetweenAccountsWithTheSameRoot() {
        val a = Conn("a", "https://nas.example/books")
        val b = Conn("b", "https://NAS.EXAMPLE.:443/b%6Foks/")
        val root = Conn("r", "https://nas.example")
        val file = "https://nas.example./books/shelf/1.cbz"
        listOf(listOf(b), listOf(root, b), listOf(root)).forEach { remaining ->
            assertNull(WebDavConnectionStore.pickConn(remaining, { it.id }, { it.baseUrl }, "webdav://a/$file"))
        }
        listOf(listOf(root, a, b), listOf(b, a, root)).forEach { conns ->
            fun pick(url: String) = WebDavConnectionStore.pickConn(conns, { it.id }, { it.baseUrl }, url)
            assertNull(pick("webdav://old/$file"))
            assertNull(pick("webdav:$file"))
            assertEquals(b, pick("webdav://b/$file"))
            assertEquals(root, pick("webdav://r/$file"))
        }
    }

    @Test
    fun propfindKeepsOnlyDirectChildrenAndPreservesLiteralPlus() {
        val base = requireNotNull(WebDavPaths.parse("https://[::1]:8443/Books%20and%20more/"))
        assertEquals("A+B 卷.cbz", WebDavPaths.child(base, "A+B%20卷.cbz")?.pathSegments?.last())
        assertEquals("A+", WebDavPaths.child(base, "/Books%20and%20more/A%2B/")?.pathSegments?.first { it == "A+" })
        listOf(
            ".", "./", "../", "../Elsewhere/", "A/B.cbz", "/Books%20and%20more%2Fsecret", "A%2FB.cbz",
            "https://other.example/Books%20and%20more/A/", "//other.example/Books%20and%20more/A/",
            "https://[::1]/Books%20and%20more/A/", "https://name:pwd@[::1]:8443/Books%20and%20more/A/",
        ).forEach { assertNull(WebDavPaths.child(base, it), it) }
        val dns = requireNotNull(WebDavPaths.parse("https://host.example/dir/"))
        assertEquals("https://host.example/dir/book/", WebDavPaths.child(dns, "https://HOST.example.:443/dir/book/").toString())
    }

    @Test
    fun historyAndSavedBreadcrumbsUseTheSameRootBoundary() {
        val root = "https://nas.example/books"
        assertEquals(
            listOf("$root/A+B", "$root/A+B/Vol%201"),
            WebDavPaths.trail(root, "https://NAS.example.:443/books/A+B/Vol%201/"),
        )
        assertEquals(emptyList<String>(), WebDavPaths.trail(root, "$root/"))
        assertNull(WebDavPaths.trail(root, "https://nas.example/bookshelf/A+B"))
        assertNull(WebDavPaths.trail(root, "https://other.example/books/A+B"))
    }
}
