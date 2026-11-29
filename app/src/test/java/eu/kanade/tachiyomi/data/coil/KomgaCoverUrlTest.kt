package eu.kanade.tachiyomi.data.coil

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KomgaCoverUrlTest {
    @Test
    fun `headers only apply to the configured server and its API namespace`() {
        val base = "https://nas.example/komga"
        assertTrue(isKomgaThumbnailUrl(base, "https://nas.example:443/komga/api/v1/books/b/thumbnail"))
        assertFalse(isKomgaThumbnailUrl(base, "http://nas.example/komga/api/v1/books/b/thumbnail"))
        assertFalse(isKomgaThumbnailUrl(base, "https://other.example/komga/api/v1/books/b/thumbnail"))
        assertFalse(isKomgaThumbnailUrl(base, "https://nas.example:9443/komga/api/v1/books/b/thumbnail"))
        assertFalse(isKomgaThumbnailUrl(base, "https://nas.example/komga-other/api/v1/books/b/thumbnail"))
        assertFalse(isKomgaThumbnailUrl(base, "https://nas.example/komga/api/../../outside"))
    }
}
