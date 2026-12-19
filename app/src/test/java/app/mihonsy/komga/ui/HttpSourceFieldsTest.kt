package app.mihonsy.komga.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HttpSourceFieldsTest {
    private val initial = parseHttpUrl("https://example.test:8443/books/my%20komga")

    @Test
    fun changingOnlyHostKeepsPortAndPathButAnAbsoluteUrlReplacesBoth() {
        val draft = SourceDraft()
        val fields = HttpSourceFields(draft, initial)
        fields.editHost("other.test")
        assertEquals("https://other.test:8443/books/my%20komga", fields.komgaUrl())
        fields.editHost(" HTTP://nas.test.:80/dav/My%20Books/ ")
        assertFalse(fields.useHttps)
        assertEquals("nas.test", fields.host)
        assertEquals("80", fields.port)
        assertEquals("/dav/My%20Books/", fields.path)
        assertEquals("http://nas.test:80/dav/My%20Books/", fields.webDavUrl())
        assertEquals("http://nas.test:80/dav/My%20Books", fields.komgaUrl())
        fields.editHost("https://other.test")
        assertEquals("https://other.test", HttpSourceFields(draft, initial).komgaUrl())
    }

    @Test
    fun ipv6AndProxyPathsRoundTripForBothSources() {
        val fields = HttpSourceFields(SourceDraft(), initial)
        fields.editHost("2001:db8::1")
        val expected = "https://[2001:db8::1]:8443/books/my%20komga"
        assertEquals(expected, fields.komgaUrl())
        assertEquals(expected, fields.webDavUrl())
        assertEquals(expected, HttpSourceFields(SourceDraft(), parseHttpUrl(expected)).komgaUrl())
        fields.editHost("http://[::1]:25600/komga")
        assertEquals("http://[::1]:25600/komga", fields.komgaUrl())
        assertEquals("http://[::1]:25600/komga", fields.webDavUrl())
    }

    @Test
    fun fullAddressesAndSeparatePathsPreserveDavNamesAndEncoding() {
        for (path in listOf(
            "/remote.php/dav/files/reader@example.test/漫画 [扫描版]/",
            "/Books/My%20Shelf/%E7%AC%AC1%E5%8D%B7/%23%3F%25/",
            "/a+b/vol.2/.../.hidden/", "/",
        )) {
            val whole = HttpSourceFields(SourceDraft(), initial)
            val separate = HttpSourceFields(SourceDraft(), initial)
            val url = "https://example.test:8443$path"
            whole.editHost(url)
            separate.path = path
            assertEquals(url, whole.webDavUrl())
            assertEquals(url, separate.webDavUrl())
            assertEquals(whole.komgaUrl(), separate.komgaUrl())
        }
    }

    @Test
    fun invalidSeparatePathsCannotBypassTheFullAddressChecks() {
        for (path in listOf(
            "//host.test/path", "https://host.test/", "/path?key=1", "/path#fragment",
            "/a\\b", "/a/./b", "/a/../b", "/a/.%2E/", "/a%2f%2e%2e%2Fb", "/a%5Cb",
            "/test%0a", "/test%xx", "/test%", "/a\nb",
        )) {
            val fields = HttpSourceFields(SourceDraft(), initial)
            fields.path = path
            assertFalse(fields.valid, path)
            assertNull(pastedSourceUrl("https://example.test/" + path.removePrefix("/")), path)
        }
    }

    @Test
    fun invalidAddressesCannotBeTestedOrSavedAndPastedCredentialsAreDiscarded() {
        val draft = SourceDraft()
        val fields = HttpSourceFields(draft, initial)
        val previous = draft.beginTest()
        for (input in listOf(
            "https://user:password@host.test/", "https://@host.test", "name@host.test",
            "https://host.test?token=hidden", "https://host.test/#private",
        )) {
            fields.editHost(input)
            assertFalse(fields.valid, input)
            assertEquals("", fields.host)
        }
        draft.finishTest(previous, "Connected")
        assertNull(draft.testMessage)
        for (input in listOf(
            "host.test/dir", "ftp://host.test", "http:///host.test", "https://a\\b", "https://a:0",
            "https://a:65536", "https://a:", "https://a:word", "https://a:1:2", "https://::1",
            "https://%65xample.test", "https://a//b", "https://a/../b", "https://a/.%2e/b",
            "https://https://other.test", "two hosts", "127.0.0.1\nexample.test", " [::1]:443:2 ",
        )) {
            fields.editHost(input)
            assertFalse(fields.valid, input)
        }
        fields.editHost("127.0.0.1")
        assertTrue(fields.valid)
        assertEquals("https://127.0.0.1:8443/books/my%20komga", fields.komgaUrl())
    }
}
