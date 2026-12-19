package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class WebtoonImageStateTest {
    @Test
    fun replacedStripOutsideTheWindowCanResumeOnceEvenIfTheOldImageNeverDecoded() {
        val page = ReaderPage(7)
        val requests = WebtoonPageRequests()
        requests.requested(page, 1)
        page.status = Page.State.Error(IOException("stale page list"))
        assertFalse(requests.needsResume(page, 1))
        page.resetForReplacement()
        assertTrue(requests.replaced(page))
        assertTrue(requests.needsResume(page, 1))
        // Until the attached, foreground holder actually dispatches the
        // request, a deferred reattach must still be able to claim it.
        assertTrue(requests.needsResume(page, 1))
        requests.requested(page, 1)
        assertFalse(requests.replaced(page))
        assertFalse(requests.needsResume(page, 1))
        page.resetForReplacement()
        assertTrue(requests.needsResume(page, 1))
    }

    @Test
    fun ordinaryScrollAndAlreadyHandledReplacementsNeverRestartTransfersOrRetryErrors() {
        val page = ReaderPage(4)
        val requests = WebtoonPageRequests()
        requests.requested(page, 1)
        assertFalse(requests.needsResume(page, 1))
        for (state in listOf(Page.State.DownloadImage, Page.State.Ready, Page.State.Error(IOException()))) {
            page.resetForReplacement()
            page.status = state
            assertFalse(requests.needsResume(page, 1))
            page.status = Page.State.Queue
            assertFalse(requests.needsResume(page, 1))
        }
        assertTrue(requests.needsResume(page, 2))
        requests.requested(page, 2)
        assertFalse(requests.needsResume(page, 2))
        page.status = Page.State.Error(IOException())
        assertFalse(requests.needsResume(page, 3))
    }

    @Test
    fun samePageAndSettingsCanShareWorkButOnlyCompletedImagesCount() {
        val page = ReaderPage(7)
        val state = WebtoonImageState()
        state.submit(page.renderIdentity, 0, "same")
        assertTrue(state.matches(page.renderIdentity, 0, "same"))
        assertFalse(state.shows(page))
        assertFalse(state.matches(page.renderIdentity, 1, "same"))
        assertFalse(state.matches(page.renderIdentity, 0, "crop"))
        assertTrue(state.markDecoded(page))
        assertTrue(state.shows(page))
        state.submit(page.renderIdentity, 0, "crop")
        assertFalse(state.shows(page))
    }

    @Test
    fun replacingBytesInPlaceInvalidatesProgressAndLateCallbacks() {
        val page = ReaderPage(7)
        val state = WebtoonImageState()
        state.submit(page.renderIdentity, 0, "same")
        assertTrue(state.markDecoded(page))
        page.resetForReplacement()
        assertTrue(state.replaced(page))
        assertFalse(state.matches(page.renderIdentity, 0, "same"))
        assertFalse(state.shows(page))
        assertFalse(state.markDecoded(page))
        assertFalse(state.owns(page))
        state.submit(page.renderIdentity, 0, "same")
        assertTrue(state.markDecoded(page))
        assertTrue(state.shows(page))
    }

    @Test
    fun failureAndRecyclingAllowRetryAndRejectTheSameIndexInAnotherBook() {
        val page = ReaderPage(7)
        val other = ReaderPage(7)
        val state = WebtoonImageState()
        state.submit(page.renderIdentity, 0, "same")
        state.clear()
        assertFalse(state.matches(page.renderIdentity, 0, "same"))
        assertFalse(state.markDecoded(page))
        state.submit(page.renderIdentity, 0, "same")
        assertTrue(state.markDecoded(page))
        assertFalse(state.shows(other))
        state.clear()
        state.submit(other.renderIdentity, 0, "same")
        assertFalse(state.markDecoded(page))
        assertTrue(state.markDecoded(other))
    }
}
