package eu.kanade.tachiyomi.ui.reader

import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class KomgaDirectoryResumeTest {
    private val key = "komga://book/accountB/book"

    private fun loaded(url: String = key): ReaderChapter {
        val chapter = ReaderChapter(ChapterImpl().apply { this.url = url })
        chapter.state = ReaderChapter.State.Loaded(List(12) { ReaderPage(it).apply { this.chapter = chapter } })
        return chapter
    }

    @Test
    fun seededChapterOpensAtItsOwnPageWithoutRewritingTheDatabase() {
        val target = loaded()
        val positions = mapOf(
            "komga://book/accountA/book" to BookProgress(Position(2)),
            key to BookProgress(Position(8)),
        )
        target.resumeFromDirectory(false, null) { positions.getValue(it) }
        assertEquals(7, target.requestedPage)
        assertEquals(0, target.chapter.last_page_read)
        assertFalse(target.chapter.read)
    }

    @Test
    fun directoryResumesTheTargetVolumesHalfEvenAfterTheActivityConsumesTheSwitch() {
        val previous = loaded("komga://book/accountB/previous").apply { chapter.id = 41L }
        val target = loaded().apply {
            chapter.id = 42L
            requestedPage = 1
            pageLoader = mockk<KomgaPageLoader>(relaxed = true)
        }
        val saved = mutableMapOf<Long, String?>()
        val resume = KomgaSplitResume { id, token -> saved[id] = token }
        resume.displayed(42L, "second-of-target")
        resume.displayed(41L, "second-of-previous")
        resume.flush()

        var reads = 0
        val half = target.resumeFromDirectory(false, Position(10), saved::get) {
            assertEquals(key, it)
            reads++
            BookProgress(baseline = Position(2), pending = Position(8))
        }
        assertEquals(1, reads)
        assertEquals(7, target.requestedPage)
        val opening = KomgaDirectoryOpen(target, half)
        assertFalse(opening.consume(previous))
        assertTrue(opening.consume(target))
        assertFalse(opening.consume(target))
        assertNull(opening.halfFor(previous))
        assertEquals("second-of-target", opening.halfFor(target))
        target.requestedPage = 8
        assertNull(opening.halfFor(target))
    }

    @Test
    fun directorySkipsHalfLookupWithoutAnExactLocalPosition() {
        val target = loaded().apply { chapter.id = 42L }
        val progress = BookProgress(Position(8))
        for (entry in listOf(
            BookProgress(),
            progress.copy(catalogOnly = true),
            progress.copy(pending = Position()),
            progress.copy(pending = Position(5), conflict = Position(10)),
            BookProgress(Position(8, completed = true)),
            BookProgress(Position(13)),
        )) {
            val half = target.resumeFromDirectory(false, Position(8), { error("Unexpected half lookup") }) { entry }
            assertNull(KomgaDirectoryOpen(target, half).halfFor(target))
        }
        assertEquals(11, target.requestedPage)
    }

    @Test
    fun downloadedDirectoryTargetVerifiesThePhysicalPageBeforeReadingItsHalf() {
        val archive = mockk<ArchivePageLoader>(relaxed = true)
        val target = loaded().apply {
            chapter.id = 42L
            pageLoader = archive
        }
        val half = target.resumeFromDirectory(false, null, { id ->
            verify(exactly = 1) { archive.verifyResumePage(7, 12) }
            assertEquals(42L, id)
            "second"
        }) { BookProgress(Position(8)) }
        assertEquals("second", half)
    }

    @Test
    fun preloadedChapterReanchorsToPendingPageWithoutAcceptingAConflict() {
        val target = loaded()
        val loader = mockk<KomgaPageLoader>(relaxed = true)
        target.pageLoader = loader
        target.requestedPage = 1
        val progress = BookProgress(Position(8), pending = Position(5), conflict = Position(10))
        target.resumeFromDirectory(false, Position(10)) { progress }
        assertEquals(4, target.requestedPage)
        verify(exactly = 0) { loader.select(any(), null) }
        assertEquals(progress, progress.review(Position(10)))
    }

    @Test
    fun laterDirectoryPageCannotCompleteAShortLegacyArchive() {
        val target = loaded()
        val archive = mockk<ArchivePageLoader>(relaxed = true)
        val failure = IOException("Cannot resume")
        every { archive.verifyResumePage(16, 12) } throws failure
        target.pageLoader = archive
        target.requestedPage = 2
        assertSame(failure, assertThrows(IOException::class.java) {
            target.resumeFromDirectory(false, Position(17)) { BookProgress() }
        })
        assertEquals(2, target.requestedPage)
        assertNull(target.pageLoader)
        assertEquals(ReaderChapter.State.Error(failure), target.state)
        verify(exactly = 1) { archive.recycle() }
    }

    @Test
    fun completedLegacyEditionUsesItsOwnLastPage() {
        val target = loaded()
        val archive = mockk<ArchivePageLoader>(relaxed = true)
        target.pageLoader = archive
        target.resumeFromDirectory(false, Position(64, true)) { BookProgress() }
        assertEquals(11, target.requestedPage)
        verify(exactly = 1) { archive.verifyResumePage(11, 12) }
        verify(exactly = 0) { archive.recycle() }
    }

    @Test
    fun completionRemainsAtTheLastPageEvenWithAnOldPageNumber() {
        val target = loaded()
        target.resumeFromDirectory(false, null) { BookProgress(Position(1, completed = true)) }
        assertEquals(11, target.requestedPage)
        target.requestedPage = 0
        target.chapter.read = true
        target.resumeFromDirectory(false, Position(4)) { BookProgress() }
        assertEquals(11, target.requestedPage)
    }

    @Test
    fun initialCatalogueEntryIsNotAReadingEvent() {
        val target = loaded()
        target.resumeFromDirectory(false, Position(6)) { BookProgress(Position()) }
        assertEquals(5, target.requestedPage)
        target.resumeFromDirectory(false, Position(8)) { BookProgress(Position(4), catalogOnly = true) }
        assertEquals(3, target.requestedPage)
        target.resumeFromDirectory(false, Position(8)) { BookProgress(Position(), catalogOnly = true) }
        assertEquals(0, target.requestedPage)
        target.resumeFromDirectory(false, Position(8)) { BookProgress(Position(1)) }
        assertEquals(0, target.requestedPage)
    }

    @Test
    fun missingJournalUsesTheDatabaseBeforeTheDirectorySnapshot() {
        val target = loaded()
        target.resumeFromDirectory(false, Position(6)) { BookProgress() }
        assertEquals(5, target.requestedPage)
        target.chapter.last_page_read = 3
        target.resumeFromDirectory(false, Position(6)) { BookProgress() }
        assertEquals(3, target.requestedPage)
    }

    @Test
    fun incognitoLegacyAndOtherSourcesDoNotReadTheJournal() {
        for (url in listOf(key, "komga://book/book", "komga://book//book", "smb://accountB/book")) {
            val target = loaded(url)
            target.requestedPage = 3
            val half = target.resumeFromDirectory(url == key, Position(9), { error("Unexpected half lookup") }) {
                error("Unexpected journal read")
            }
            assertNull(half)
            assertEquals(3, target.requestedPage)
        }
    }
}
