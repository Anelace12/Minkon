package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.every
import io.mockk.mockk
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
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
    fun wholeLandscapeImageCanOnlyKeepTheSamePreviouslyDrawnPortraitHalf() {
        val archive = mockk<ArchivePageLoader>()
        every { archive.komgaSplitEdition } returns "edition-1"
        val chapter = ReaderChapter(ChapterImpl().apply { id = 42L }).apply { pageLoader = archive }
        val pages = List(12) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val page = pages[7]
        KomgaSplitResume.identify(page.renderIdentity, Buffer().writeUtf8("wide-page"))
        val saved = requireNotNull(KomgaSplitResume.token(InsertPage(page), Side.LEFT))
        val frame = longArrayOf(42L, 7L, 0L)
        fun retained(side: Side = Side.LEFT, previous: LongArray? = frame) =
            KomgaSplitResume.confirmedHalf(page, side, saved, previous)

        assertEquals(saved, retained())
        assertNull(retained(Side.RIGHT))
        assertNull(retained(previous = null))
        assertNull(retained(previous = longArrayOf(41L, 7L)))
        assertNull(retained(previous = longArrayOf(42L, 6L)))
        every { archive.komgaSplitEdition } returns "edition-2"
        assertNull(retained())
        every { archive.komgaSplitEdition } returns "edition-1"
        page.resetForReplacement()
        assertNull(retained())
        KomgaSplitResume.identify(page.renderIdentity, Buffer().writeUtf8("new-image"))
        assertNull(retained())
    }

    @Test
    fun cancellingADistantServerJumpCanRestoreOnlyTheHalfActuallyDrawn() {
        val archive = mockk<ArchivePageLoader>()
        every { archive.komgaSplitEdition } returns "edition-1"
        val chapter = ReaderChapter(ChapterImpl().apply { id = 42L }).apply { pageLoader = archive }
        val pages = List(12) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val parent = pages[7]
        val half = InsertPage(parent)
        val remote = pages[1]
        val frame = longArrayOf(42L, 7L, 0L)
        val progress = RenderedPageProgress()
        KomgaSplitResume.identify(parent.renderIdentity, Buffer().writeUtf8("wide-page"))
        progress.select(parent, null)
        assertEquals(Position(8), progress.render(parent, null))
        // The insert is preloaded but has never been selected or drawn.
        assertNull(progress.render(half, null))
        assertNull(KomgaSplitResume.confirmedHalf(half, Side.LEFT, null, frame))
        assertEquals(Position(8), progress.select(half, null))
        val saved = requireNotNull(KomgaSplitResume.token(half, Side.LEFT))
        val conflict = BookProgress(pending = Position(8), conflict = Position(2))
        assertNull(progress.requestServer(remote, conflict))
        assertNull(progress.select(remote, null))
        progress.invalidate(half)
        assertSame(remote, progress.cancelServer())
        assertNull(progress.render(remote, null))
        assertNull(progress.confirmServer(remote))

        // Re-selecting local while the returning holder is still loading must retain its side.
        assertEquals(saved, KomgaSplitResume.confirmedHalf(half, Side.LEFT, saved, frame))
        assertNull(progress.select(half, null))
        assertEquals(saved, KomgaSplitResume.confirmedHalf(half, Side.LEFT, saved, frame))
        assertNull(KomgaSplitResume.confirmedHalf(half, Side.RIGHT, saved, frame))
        assertEquals(Position(8), progress.render(half, null))
        parent.stream = { byteArrayOf(1).inputStream() }
        assertNull(KomgaSplitResume.confirmedHalf(half, Side.LEFT, saved, frame))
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
