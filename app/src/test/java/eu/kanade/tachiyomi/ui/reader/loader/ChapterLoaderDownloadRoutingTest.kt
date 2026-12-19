package eu.kanade.tachiyomi.ui.reader.loader

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import app.mihonsy.komga.data.download.KomgaDownloadEntry
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.smb.SmbCoverCache
import app.mihonsy.komga.data.webdav.WebDavCoverCache
import app.mihonsy.komga.source.KomgaSource
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mihon.core.common.archive.ArchiveHandle
import mihon.core.common.archive.indexedArchiveHandle
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.InjektScope
import java.io.File
import java.io.IOException
import java.util.zip.ZipException

class ChapterLoaderDownloadRoutingTest {
    private val manga = Manga.create().copy(ogTitle = "Fixture series", source = 42L)
    private val chapter = ReaderChapter(mockk<Chapter> {
        every { name } returns "Fixture chapter"
        every { scanlator } returns null
        every { url } returns "book/fixture"
    })
    @TempDir lateinit var directory: File

    private val komgaDownloads = mockk<SharedPreferences> {
        every { getString("fixture", null) } returns null
    }
    private val context = mockk<Context> {
        every { getExternalFilesDir(null) } answers { directory }
        every { getSharedPreferences("komga_downloads_fixture-partition", Context.MODE_PRIVATE) } returns komgaDownloads
        every { applicationContext } returns this
    }
    private val provider = mockk<DownloadProvider>()

    @Test
    fun localDirectoryDoesNotResolveGenericDownloads() {
        val manager = unusedManager()
        val source = mockk<LocalSource> {
            every { getFormat(chapter.chapter) } returns Format.Directory(mockk())
        }

        assertInstanceOf(DirectoryPageLoader::class.java, loader(source, manager).getPageLoader(chapter))
        assertFalse(manager.isInitialized())
    }

    @Test
    fun smbAndWebDavRemainFileSourcesWithoutResolvingGenericDownloads() {
        val manager = unusedManager()
        val source = mockk<LocalSource>()
        mockkObject(SmbCoverCache, WebDavCoverCache) {
            every { SmbCoverCache.generateAsync(context, any()) } returns Unit
            every { WebDavCoverCache.generateAsync(context, any(), any(), any()) } returns Unit
            val chapterLoader = loader(source, manager)
            every { source.getFormat(chapter.chapter) } returns Format.RemotePdf("smb://fixture/book.pdf")
            assertInstanceOf(PdfPageLoader::class.java, chapterLoader.getPageLoader(chapter))
            verify(exactly = 1) { SmbCoverCache.generateAsync(context, "smb://fixture/book.pdf") }

            every { source.getFormat(chapter.chapter) } returns Format.RemotePdf("webdav://fixture/book.pdf")
            assertInstanceOf(PdfPageLoader::class.java, chapterLoader.getPageLoader(chapter))
            verify(exactly = 1) { WebDavCoverCache.generateAsync(context, "webdav://fixture/book.pdf", any(), any()) }
        }
        assertFalse(manager.isInitialized())
    }

    @Test
    fun komgaUsesSourceScopedWholeBookDownloadWithoutResolvingGenericDownloads() {
        val manager = unusedManager()
        val source = komgaSource()
        val book = directory.resolve("fixture.cbz").apply { writeText("Mocked archive") }
        every { komgaDownloads.getString("fixture", null) } returns
            Json.encodeToString(KomgaDownloadEntry(status = "completed", path = book.absolutePath))
        val application = mockk<Application> {
            every { externalCacheDir } returns directory
            every { getString(eu.kanade.tachiyomi.R.string.download_file_changed) } returns "Changed"
        }
        val prefs = mockk<ReaderPreferences> {
            every { archiveReaderMode.get() } returns ReaderPreferences.ArchiveReaderMode.LOAD_FROM_FILE
        }
        val inject = mockk<InjektScope> {
            every { getInstance<Application>(Application::class.java) } returns application
            every { getInstance<ReaderPreferences>(ReaderPreferences::class.java) } returns prefs
        }
        mockkStatic("mihon.core.common.archive.ArchiveReaderKt", "uy.kohesive.injekt.InjektKt") {
            every { Injekt } returns inject
            every { any<UniFile>().indexedArchiveHandle(context) } returns mockk(relaxed = true)

            val archive = assertInstanceOf(ArchivePageLoader::class.java, loader(source, manager).getPageLoader(chapter))
            try {
                archive.verifyResumePage(0, 1)
                archive.verifyResumePage(11, 12)
                assertThrows(IOException::class.java) { archive.verifyResumePage(12, 12) }
                assertThrows(IOException::class.java) { archive.verifyResumePage(27, 1) }
            } finally {
                archive.recycle()
            }
            verify(exactly = 1) { source.forUrl("book/fixture") }
            verify(exactly = 1) { komgaDownloads.getString("fixture", null) }
        }
        verify(exactly = 0) { context.getExternalFilesDir(null) }
        verify(exactly = 0) { provider.findChapterDir(any(), any(), any(), any(), any()) }
        assertFalse(manager.isInitialized())
    }

    @Test
    fun explicitStartsOverrideLegacyHistoryAndCompletedVolumesKeepTheirLastPageSemantics() {
        assertEquals(0, legacyResumeIndex(requested = 0, saved = 27, completed = false))
        assertEquals(12, legacyResumeIndex(requested = 12, saved = 27, completed = false))
        assertEquals(27, legacyResumeIndex(requested = null, saved = 27, completed = false))
        assertNull(legacyResumeIndex(requested = 63, saved = 63, completed = true))
    }

    @Test
    fun komgaRefusesAnEmptyOrTruncatedLocalFileBeforeStartingTheReader() {
        val manager = unusedManager()
        val source = komgaSource()
        val book = directory.resolve("fixture.cbz").apply { createNewFile() }
        every { context.getString(eu.kanade.tachiyomi.R.string.download_file_changed) } returns "Changed"
        every { komgaDownloads.getString("fixture", null) } returns
            Json.encodeToString(KomgaDownloadEntry("completed", book.absolutePath, total = 100, pageCount = 64))
        for (length in listOf(0, 50, 150)) {
            book.writeBytes(ByteArray(length))
            assertThrows(IOException::class.java) { loader(source, manager).getPageLoader(chapter) }
        }
        assertFalse(manager.isInitialized())
    }

    @Test
    fun unreadableArchiveIsRecheckedButInterruptedReadsDoNotFlagTheCopy() {
        val entry = installCopy()
        val loader = loader(komgaSource(), unusedManager())
        val store = KomgaDownloadStore(context, "fixture-partition")
        mockkStatic("mihon.core.common.archive.ArchiveReaderKt") {
            for (error in listOf(IOException(), SecurityException(), CancellationException(), OutOfMemoryError())) {
                every { any<UniFile>().indexedArchiveHandle(context) } throws error
                assertSame(error, assertThrows(error.javaClass) { loader.getPageLoader(chapter) })
                assertEquals(entry, store.getStatus("fixture"))
            }
            val invalid = ZipException("Invalid archive")
            every { any<UniFile>().indexedArchiveHandle(context) } throws invalid
            assertSame(invalid, assertThrows(IOException::class.java) { loader.getPageLoader(chapter) }.cause)
            val flagged = entry.copy(recheckPages = true)
            assertEquals(flagged, store.getStatus("fixture"))
            assertTrue(requireNotNull(store.localCopy(flagged)).changed)
            every { any<UniFile>().indexedArchiveHandle(context) } throws IOException("Provider busy")
            assertNull(store.localCopy(flagged))
            every { any<UniFile>().indexedArchiveHandle(context) } throws CancellationException()
            assertThrows(CancellationException::class.java) { store.localCopy(flagged) }
        }
    }

    @Test
    fun archiveDirectoryFailureAfterOpenAlsoFlagsTheConfirmedCopy() {
        val entry = installCopy()
        val archive = mockk<ArchiveHandle>(relaxed = true)
        val failure = ZipException("Invalid directory")
        every { archive.useEntries<List<*>>(any()) } throws failure
        val application = mockk<Application> { every { externalCacheDir } returns directory }
        val prefs = mockk<ReaderPreferences> {
            every { archiveReaderMode.get() } returns ReaderPreferences.ArchiveReaderMode.LOAD_FROM_FILE
        }
        val inject = mockk<InjektScope> {
            every { getInstance<Application>(Application::class.java) } returns application
            every { getInstance<ReaderPreferences>(ReaderPreferences::class.java) } returns prefs
        }
        mockkStatic("mihon.core.common.archive.ArchiveReaderKt", "uy.kohesive.injekt.InjektKt") {
            every { Injekt } returns inject
            every { any<UniFile>().indexedArchiveHandle(context) } returns archive
            val pages = loader(komgaSource(), unusedManager()).getPageLoader(chapter)
            try {
                assertSame(failure, assertThrows(IOException::class.java) { runBlocking { pages.getPages() } }.cause)
            } finally {
                pages.recycle()
            }
            verify(exactly = 1) { archive.close() }
            assertEquals(
                entry.copy(recheckPages = true),
                KomgaDownloadStore(context, "fixture-partition").getStatus("fixture"),
            )
        }
    }

    private fun installCopy(): KomgaDownloadEntry {
        val book = directory.resolve("fixture.cbz").apply { writeBytes(ByteArray(100)) }
        val entry = KomgaDownloadEntry("completed", book.absolutePath, total = 100, pageCount = 64)
        var raw = Json.encodeToString(entry)
        val editor = mockk<SharedPreferences.Editor>()
        every { context.getString(eu.kanade.tachiyomi.R.string.download_file_changed) } returns "Changed"
        every { komgaDownloads.getString("fixture", null) } answers { raw }
        every { komgaDownloads.edit() } returns editor
        every { editor.putString("fixture", any()) } answers { raw = secondArg(); editor }
        every { editor.commit() } returns true
        return entry
    }

    @Test
    fun komgaStreamsWithoutResolvingGenericDownloadsWhenNeitherStoreHasTheBook() {
        val manager = unusedManager()
        val source = komgaSource()
        val inject = mockk<InjektScope> {
            every { getInstance<ChapterCache>(ChapterCache::class.java) } returns mockk()
        }
        mockkStatic("uy.kohesive.injekt.InjektKt") {
            every { Injekt } returns inject
            val pageLoader = assertInstanceOf(KomgaPageLoader::class.java, loader(source, manager).getPageLoader(chapter))
            pageLoader.recycle()
        }
        verify(exactly = 0) { context.getExternalFilesDir(null) }
        verify(exactly = 0) { provider.findChapterDir(any(), any(), any(), any(), any()) }
        assertFalse(manager.isInitialized())
    }

    @Test
    fun genericHttpSourceStillUsesItsDownloadedChapterBeforeStreaming() {
        val manager = lazy {
            mockk<DownloadManager> {
                every { isChapterDownloaded("Fixture chapter", null, "book/fixture", "Fixture series", 42L, true) } returns true
            }
        }
        val source = mockk<HttpSource>()
        val chapterLoader = loader(source, manager)
        assertFalse(manager.isInitialized())

        assertInstanceOf(DownloadPageLoader::class.java, chapterLoader.getPageLoader(chapter))
        assertTrue(manager.isInitialized())
        verify(exactly = 1) {
            manager.value.isChapterDownloaded("Fixture chapter", null, "book/fixture", "Fixture series", 42L, true)
        }
    }

    private fun komgaSource(): KomgaSource {
        val pinned = mockk<KomgaSource> { every { readerPartition } returns "fixture-partition" }
        return mockk<KomgaSource> { every { forUrl("book/fixture") } returns pinned }
    }

    private fun unusedManager(): Lazy<DownloadManager> = lazy { error("Generic downloads should remain unresolved") }

    private fun loader(source: Source, manager: Lazy<DownloadManager>) = ChapterLoader(
        context = context,
        downloadManager = manager,
        downloadProvider = provider,
        manga = manga,
        source = source,
        readerPrefs = mockk(),
    )
}
