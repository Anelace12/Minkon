package eu.kanade.tachiyomi.data.coil

import android.content.Context
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.source.KomgaSource
import coil3.getOrDefault
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaCover

class KomgaCoverUrlTest {
    @Test
    fun `page thumbnail requests carry the book account scope even on a shared server`() {
        val connection = KomgaConnection(baseUrl = "https://nas.example/komga", apiKey = "reader-a")
        val first = KomgaApiClient(connection)
        val second = KomgaApiClient(connection.copy(apiKey = "reader-b"))
        val context = mockk<Context>(relaxed = true)
        val firstRequest = first.thumbnailImageRequest(context, first.pageThumbnailUrl("book", 2))
        val secondRequest = second.thumbnailImageRequest(context, second.pageThumbnailUrl("book", 2))

        val thumbnail = firstRequest.data as MangaCover
        assertEquals("https://nas.example/komga/api/v1/books/book/pages/2/thumbnail", thumbnail.url)
        assertEquals(KomgaSource.ID, thumbnail.sourceId)
        assertEquals(thumbnail, secondRequest.data)
        val firstScope = firstRequest.extras.getOrDefault(MangaCoverFetcher.KOMGA_SOURCE_URL)
        val secondScope = secondRequest.extras.getOrDefault(MangaCoverFetcher.KOMGA_SOURCE_URL)
        assertEquals(first.seriesUrl(""), firstScope)
        assertEquals(second.seriesUrl(""), secondScope)
        assertNotEquals(firstScope, secondScope)
        assertFalse(firstRequest.extras.getOrDefault(MangaCoverFetcher.USE_CUSTOM_COVER_KEY))
    }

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
