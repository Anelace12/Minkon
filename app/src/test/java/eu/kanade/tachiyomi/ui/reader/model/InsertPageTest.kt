package eu.kanade.tachiyomi.ui.reader.model

import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import io.mockk.mockk
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import java.io.IOException

class InsertPageTest {
    private fun source(loader: PageLoader) = ReaderPage(3).apply {
        chapter = ReaderChapter(mockk<Chapter>()).also { it.pageLoader = loader }
        stream = { "initial".byteInputStream() }
        publishKomgaStatus(Page.State.Ready)
    }

    @Test
    fun secondHalfObservesARefillEvenWhenTheUiMissesTheIntermediateQueue() = runTest {
        val loader = mockk<KomgaPageLoader>()
        val page = source(loader)
        var contents = "initial"
        page.stream = { contents.byteInputStream() }
        val half = InsertPage(page)
        val draws = mutableListOf<String>()
        val identity = page.renderIdentity
        backgroundScope.launch {
            half.loadTarget.displayStatus(loader).collectLatest {
                if (it == Page.State.Ready) draws += half.stream!!.invoke().reader().use { input -> input.readText() }
            }
        }
        testScheduler.runCurrent()
        page.publishKomgaStatus(Page.State.Queue)
        contents = "refilled"
        page.publishKomgaStatus(Page.State.Ready)
        testScheduler.runCurrent()
        page.publishKomgaStatus(Page.State.Ready)
        testScheduler.runCurrent()
        assertSame(identity, page.renderIdentity)
        assertEquals(listOf("initial", "refilled"), draws)
    }

    @Test
    fun secondHalfRetriesThePhysicalFileAndRetainsItsOwnSlot() {
        val page = source(mockk<KomgaPageLoader>())
        val half = InsertPage(page)
        val error = Page.State.Error(IOException())
        page.publishKomgaStatus(error)
        assertSame(page, half.loadTarget)
        assertSame(error, half.loadTarget.status)
        assertSame(Page.State.Ready, half.status)
        page.publishKomgaStatus(Page.State.Ready)
        assertSame(Page.State.Ready, half.loadTarget.status)
    }

    @Test
    fun nonKomgaLoadersKeepTheirOwnHalfStreamAndStatus() {
        val parent = source(mockk<PageLoader>())
        val half = InsertPage(parent)
        assertSame(half, half.loadTarget)
        assertSame(parent.stream, half.stream)
        parent.status = Page.State.Queue
        assertSame(Page.State.Ready, half.status)
    }
}
