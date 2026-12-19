package eu.kanade.tachiyomi.ui.reader.viewer

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.webview.webViewUrl
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ReaderPageErrorTest {
    private val image = "https://example.test/api/v1/books/7/pages/2"
    private val source = 42L

    private fun httpPage() = ReaderPage(1, imageUrl = image).apply {
        chapter = ReaderChapter(ChapterImpl().apply { url = "/chapter/7" })
        chapter.pageLoader = mockk<HttpPageLoader> { every { isRecycled } returns false }
    }

    @Test
    fun oldKomgaIntentsAreRejectedEvenWhenTheUrlIsAnOrdinaryHttpsAddress() {
        assertNull(webViewUrl(KomgaSource.ID, image))
        assertNull(webViewUrl(KomgaSource.ID, "https://example.test/image.jpg"))
        assertNull(webViewUrl(source, "komga://book/account/7"))
    }

    @Test
    fun aReaderCannotUseAnotherSourcesHeadersForAKomgaPage() {
        val page = httpPage()
        assertNull(page.webViewImageUrl(KomgaSource.ID))
        assertNull(page.webViewImageUrl(null))
        page.chapter.chapter.url = "komga://book/account/7"
        assertNull(page.webViewImageUrl(source))
        page.chapter.chapter.url = "komga://book/7"
        assertNull(page.webViewImageUrl(source))
    }

    @Test
    fun anOldPageStopsOfferingItsUrlWhenTheLoaderIsRecycledOrReplaced() {
        val page = httpPage()
        assertEquals(image, page.webViewImageUrl(source))
        page.chapter.pageLoader = mockk<HttpPageLoader> { every { isRecycled } returns true }
        assertNull(page.webViewImageUrl(source))
        page.chapter.pageLoader = mockk<KomgaPageLoader>()
        assertNull(page.webViewImageUrl(source))
        page.chapter.pageLoader = null
        assertNull(page.webViewImageUrl(source))
    }

    @Test
    fun ordinarySourcesKeepTheirExactImageUrlAndDropInvalidReplacements() {
        val page = httpPage()
        for (url in listOf("http://example.test/2.jpg", "HTTPS://example.test/i?x=a%2Fb&y=2")) {
            page.imageUrl = url
            assertEquals(url, page.webViewImageUrl(source))
        }
        for (url in listOf(null, "httpx://example.test", "https://", "file:///tmp/2.jpg", "content://fixture/2")) {
            page.imageUrl = url
            assertNull(page.webViewImageUrl(source))
        }
    }
}
