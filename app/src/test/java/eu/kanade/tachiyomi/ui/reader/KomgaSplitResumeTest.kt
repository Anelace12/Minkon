package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.sync.BookProgress
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import okio.Buffer
import app.mihonsy.komga.data.sync.Position
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tachiyomi.core.common.util.system.ImageUtil.Side

class KomgaSplitResumeTest {
    @Test
    fun returningToTheFirstHalfClearsTheMarkerWithoutWritingEveryTurn() {
        val saved = mutableListOf<Pair<Long, String?>>()
        val resume = KomgaSplitResume { id, half -> saved += id to half }
        resume.displayed(42, "second")
        resume.displayed(42, null)
        resume.displayed(42, "second")
        assertTrue(saved.isEmpty())
        resume.flush()
        resume.flush()
        resume.displayed(42, null)
        resume.flush()
        assertEquals(listOf(42L to "second", 42L to null), saved)
    }

    @Test
    fun switchingVolumesSavesTheLastVisibleHalfForEachChapter() {
        val saved = mutableMapOf<Long, String?>()
        val resume = KomgaSplitResume { id, half -> saved[id] = half }
        resume.displayed(41, "first-book")
        resume.displayed(42, null)
        assertEquals(mapOf(41L to "first-book"), saved)
        resume.displayed(42, "next-book")
        resume.flush()
        assertEquals(mapOf(41L to "first-book", 42L to "next-book"), saved)
    }

    @Test
    fun onlyAnActualUnambiguousLocalResumeMaySkipTheFirstHalf() {
        val position = Position(8)
        val local = BookProgress(baseline = position)
        assertTrue(KomgaSplitResume.canResume(local, false))
        assertTrue(KomgaSplitResume.canResume(local.copy(pending = Position(7)), false))
        assertFalse(KomgaSplitResume.canResume(local, true))
        assertFalse(KomgaSplitResume.canResume(local.copy(catalogOnly = true), false))
        assertFalse(KomgaSplitResume.canResume(local.copy(pending = Position()), false))
        assertFalse(KomgaSplitResume.canResume(local.copy(conflict = Position(12)), false))
        assertFalse(KomgaSplitResume.canResume(BookProgress(baseline = Position(8, true)), false))
        assertFalse(KomgaSplitResume.canResume(null, false))
    }

    @Test
    fun tokenRejectsOtherAccountsNewEditionsPagesAndOrders() {
        val token = KomgaSplitResume.token("a/edition1", 7, Side.LEFT, "image")
        assertEquals(token, KomgaSplitResume.token("a/edition1", 7, Side.LEFT, "image"))
        assertNotEquals(token, KomgaSplitResume.token("b/edition1", 7, Side.LEFT, "image"))
        assertNotEquals(token, KomgaSplitResume.token("a/edition2", 7, Side.LEFT, "image"))
        assertNotEquals(token, KomgaSplitResume.token("a/edition1", 8, Side.LEFT, "image"))
        assertNotEquals(token, KomgaSplitResume.token("a/edition1", 7, Side.RIGHT, "image"))
        assertNotEquals(token, KomgaSplitResume.token("a/edition1", 7, Side.LEFT, "different"))
        assertNull(KomgaSplitResume.token(null, 7, Side.LEFT, "image"))
    }

    @Test
    fun recreationUsesTheLatestDrawEvenAfterGoingBackToTheFirstHalf() {
        assertEquals("old", KomgaSplitResume.opening("old", false, null))
        assertNull(KomgaSplitResume.opening("old", true, null))
        assertEquals("new", KomgaSplitResume.opening(null, true, "new"))
        assertEquals("new", KomgaSplitResume.opening("old", true, "new"))
    }

    @Test
    fun compressedBytesAreNotConsumedAndAReplacedImageGetsANewIdentity() {
        val page = ReaderPage(7)
        val bytes = Buffer().writeUtf8("jpeg-1")
        val first = page.renderIdentity
        KomgaSplitResume.identify(first, bytes)
        assertEquals("jpeg-1", bytes.readUtf8())
        assertEquals(64, first.splitDigest?.length)
        page.resetForReplacement()
        assertNull(page.renderIdentity.splitDigest)
        KomgaSplitResume.identify(page.renderIdentity, Buffer().writeUtf8("jpeg-2"))
        assertNotEquals(first.splitDigest, page.renderIdentity.splitDigest)
    }

    @Test
    fun verifiedDownloadsHaveAccountAndCopySpecificMarkers() {
        val entry = KomgaDownloadEntry("completed", path = "copy-1", pageCount = 64, total = 30, completedAt = 1)
        fun edition(copy: KomgaDownloadEntry, account: String = "a") =
            KomgaSplitResume.downloadEdition(account, "volume", copy)
        assertEquals(64, edition(entry)?.length)
        assertNotEquals(edition(entry), edition(entry, "b"))
        assertNotEquals(edition(entry), edition(entry.copy(path = "copy-2")))
        assertNull(edition(entry.copy(status = "error")))
        assertNull(edition(entry.copy(recheckPages = true)))
        assertNull(edition(entry.copy(pageCount = 0)))
        assertNull(edition(entry.copy(total = 0)))
        assertNull(edition(entry.copy(completedAt = 0)))
    }
}
