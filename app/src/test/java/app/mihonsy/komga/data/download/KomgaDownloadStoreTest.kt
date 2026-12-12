package app.mihonsy.komga.data.download

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import com.hippo.unifile.UniFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class KomgaDownloadStoreTest {
    @TempDir lateinit var directory: File
    private val context = mockk<Context>()
    private val entries = mutableMapOf<String, String>()
    private var failNextCommit = false
    private lateinit var store: KomgaDownloadStore

    @BeforeEach
    fun setUp() {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxUnitFun = true)
        every { context.getExternalFilesDir(null) } returns directory
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        every { context.getString(any()) } returns "Index write failed"
        every { prefs.all } answers { entries.toMap() }
        every { prefs.getString(any(), null) } answers { entries[firstArg<String>()] }
        every { prefs.contains(any()) } answers { entries.containsKey(firstArg<String>()) }
        every { prefs.edit() } returns editor
        // Android publishes the in-memory value even when the disk commit fails.
        every { editor.putString(any(), any()) } answers {
            val value = secondArg<String?>()
            if (value == null) entries.remove(firstArg<String>()) else entries[firstArg<String>()] = value
            editor
        }
        every { editor.remove(any()) } answers { entries.remove(firstArg<String>()); editor }
        every { editor.commit() } answers { (!failNextCommit).also { failNextCommit = false } }
        store = KomgaDownloadStore(context, "A")
    }

    @Test
    fun aReaderReportingMissingPagesCannotInvalidateANewerReplacement() {
        save("old.cbz")
        val old = requireNotNull(store.getStatus("1"))
        store.flagMissingPages("1", old)
        assertTrue(requireNotNull(store.getStatus("1")).recheckPages)
        save("replacement.cbz")
        store.flagMissingPages("1", old)
        assertFalse(requireNotNull(store.getStatus("1")).recheckPages)
    }

    @Test
    fun independentScreensShareOnlyTheMatchingBookLock() = runBlocking {
        val otherScreen = KomgaDownloadStore(context, "A")
        val otherSource = KomgaDownloadStore(context, "B")
        store.withBook("1", busy = { error("Unexpected owner") }) {
            assertTrue(otherScreen.isActive("1"))
            assertFalse(otherSource.isActive("1"))
            assertEquals(setOf("1"), otherScreen.activeBookIds.first())
            assertFalse(otherScreen.withBook("1", busy = { false }) { true })
            assertTrue(otherSource.withBook("1", busy = { false }) { true })
            assertTrue(otherScreen.withBook("2", busy = { false }) { true })
        }
        assertThrows(CancellationException::class.java) {
            store.withBook<Unit>("1", busy = { error("Unexpected owner") }) { throw CancellationException() }
        }
        assertFalse(otherScreen.isActive("1"))
    }

    @Test
    fun queuedBooksAreReservedAcrossScreensAndCancellationReleasesThem() = runTest {
        val otherScreen = KomgaDownloadStore(context, "A")
        val queued = mutableListOf<String>()
        val started = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        fun submit(screen: KomgaDownloadStore, id: String) = launch(start = CoroutineStart.UNDISPATCHED) {
            screen.withDownloadSlot(id, busy = { error("Unexpected duplicate") }, queued = { queued.add(id) }) {
                started.add(id)
                release.await()
            }
        }
        val first = submit(store, "a")
        val second = submit(otherScreen, "b")
        val waiting = submit(store, "c")
        assertEquals(listOf("a", "b", "c"), queued)
        assertEquals(listOf("a", "b"), started)
        assertTrue(otherScreen.isActive("c"))
        var duplicate = false
        otherScreen.withDownloadSlot("c", busy = { duplicate = true }, queued = { error("Queued twice") }) {
            error("Started twice")
        }
        assertTrue(duplicate)
        waiting.cancelAndJoin()
        assertFalse(store.isActive("c"))
        assertNull(store.getStatus("c"))
        val retry = submit(otherScreen, "c")
        first.cancelAndJoin()
        release.complete(Unit)
        second.join()
        retry.join()
        assertEquals(listOf("a", "b", "c"), started)
        assertTrue(store.activeBookIds.first().isEmpty())
    }

    @Test
    fun coverDownloadsAreDeduplicatedByAccountAndPublishedOnlyWhenComplete() = runTest {
        val a = store.coverFile("series")
        val b = KomgaDownloadStore(context, "B").coverFile("series")
        val release = CompletableDeferred<Unit>()
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            cacheDownloadCover(a) {
                release.await()
                "first".toByteArray()
            }
        }
        cacheDownloadCover(a) { error("Duplicate cover fetch") }
        cacheDownloadCover(b) { "second".toByteArray() }
        assertFalse(a.exists())
        assertEquals("second", b.readText())
        active.cancelAndJoin()
        cacheDownloadCover(a) { "retry".toByteArray() }
        cacheDownloadCover(a) { error("Already cached") }
        assertEquals("retry", a.readText())
        assertEquals(listOf(a), a.parentFile!!.listFiles()!!.toList())
    }

    @Test
    fun failedRetryAndCancellationPreserveLegacyCopyAndMetadata() {
        val old = """{"status":"completed","path":"/old.cbz","seriesId":"s"}"""
        entries["1"] = old
        assertEquals(0, store.markQueued("1")?.pageCount)
        store.cancelQueued("1")
        store.markError("1")
        failNextCommit = true
        assertThrows(IOException::class.java) { save("new.cbz") }
        assertEquals(old, entries["1"])
        save("new.cbz")
        val saved = requireNotNull(store.getStatus("1"))
        assertEquals(32, saved.totalBooks)
        assertEquals(64, saved.pageCount)
        assertEquals(300L, saved.total)
        store.cancelQueued("1")
        store.markError("1")
        assertEquals(saved, store.getStatus("1"))
    }

    @Test
    fun deleteRequiresTheConfirmedCopyAndDurableIndexChange() {
        val book = store.root.resolve("book.cbz").apply { parentFile!!.mkdirs(); writeText("old") }
        save(book.absolutePath)
        val expected = requireNotNull(store.getStatus("1"))
        assertFalse(store.deleteWithFile("1", expected.copy(path = "old.cbz")))
        store.withBook("1", busy = { error("Unexpected owner") }) {
            assertFalse(store.deleteWithFile("1", expected))
        }
        failNextCommit = true
        assertFalse(store.deleteWithFile("1", expected))
        assertEquals("old", book.readText())
        assertEquals(expected, store.getStatus("1"))
        assertTrue(store.deleteWithFile("1", expected))
        assertFalse(book.exists())
        assertNull(store.getStatus("1"))
    }

    @Test
    fun sharedLegacyPathAndEncodedFileUriAreTheSameCopy() {
        val file = store.root.resolve("A+B/a b.cbz").apply { parentFile!!.mkdirs(); writeText("shared") }
        val encoded = "file://" + file.toURI().rawPath
        save(encoded)
        val old = requireNotNull(store.getStatus("1"))
        entries["2"] = Json.encodeToString(old.copy(path = file.absolutePath))
        assertFalse(store.deleteWithFile("1", old))
        assertEquals(old, store.getStatus("1"))
        assertFalse(store.deleteCopy(encoded))
        assertEquals("shared", file.readText())
        entries.remove("2")
        assertTrue(store.deleteWithFile("1", old))
        assertFalse(file.exists())
    }

    @Test
    fun missingFileOrDirectoryCannotBeSilentlyRemovedFromTheIndex() {
        val folder = store.root.resolve("series").apply { mkdirs() }
        for (file in listOf(folder, folder.resolve("gone.cbz"))) {
            save(file.absolutePath)
            val old = requireNotNull(store.getStatus("1"))
            assertFalse(store.deleteWithFile("1", old))
            assertEquals(old, store.getStatus("1"))
        }
        assertTrue(folder.isDirectory)
    }

    @Test
    fun originalSafGrantMustStillContainTheExactDocumentAndNoOtherRowMayOwnIt() {
        val path = "content://fixture/tree/old/document/42"
        val alias = "content://fixture/tree/another/document/42"
        val requested = mockk<Uri>()
        val sameDocument = mockk<Uri>()
        val originalTree = mockk<Uri>()
        val other = mockk<Uri>()
        val tree = mockk<UniFile>()
        val download = mockk<UniFile>()
        val partition = mockk<UniFile>()
        val series = mockk<UniFile>()
        val file = mockk<UniFile>()
        val listed = mockk<UniFile>()
        mockkStatic(Uri::class, DocumentsContract::class, UniFile::class) {
            every { Uri.parse(path) } returns requested
            every { Uri.parse(alias) } returns sameDocument
            every { requested.authority } returns "fixture"
            every { sameDocument.authority } returns "fixture"
            every { DocumentsContract.isTreeUri(requested) } returns true
            every { DocumentsContract.isDocumentUri(context, requested) } returns true
            every { DocumentsContract.getDocumentId(requested) } returns "42"
            every { DocumentsContract.getDocumentId(sameDocument) } returns "42"
            every { DocumentsContract.getTreeDocumentId(requested) } returns "old"
            every { DocumentsContract.buildTreeDocumentUri("fixture", "old") } returns originalTree
            every { UniFile.fromUri(context, originalTree) } returns tree
            every { UniFile.fromUri(context, requested) } returns file
            every { tree.findFile("download") } returns download
            every { download.findFile("A") } returns partition
            every { partition.isDirectory } returns true
            every { partition.listFiles() } returns arrayOf(series)
            every { series.isDirectory } returns true
            every { series.findFile("volume.cbz") } returns listed
            every { file.name } returns "volume.cbz"
            every { file.isFile } returns true
            every { file.delete() } returns true
            every { listed.uri } returns other
            save(path)
            val old = requireNotNull(store.getStatus("1"))
            assertFalse(store.deleteWithFile("1", old))
            assertFalse(store.deleteCopy(path))
            assertEquals(old, store.getStatus("1"))
            every { listed.uri } returns requested
            entries["2"] = Json.encodeToString(old.copy(path = alias))
            assertFalse(store.deleteWithFile("1", old))
            verify(exactly = 0) { file.delete() }
            entries.remove("2")
            assertTrue(store.deleteWithFile("1", old))
            verify(exactly = 1) { file.delete() }
        }
    }

    @Test
    fun deletionCannotReachAnotherSourcesFolderOrUseAnErrorAsAPath() {
        val other = directory.resolve("komga/B/book.cbz").apply { parentFile!!.mkdirs(); writeText("other") }
        save(other.absolutePath)
        val old = requireNotNull(store.getStatus("1"))
        assertFalse(store.deleteWithFile("1", old))
        assertEquals(old, store.getStatus("1"))
        val error = old.copy(status = "error")
        entries["1"] = Json.encodeToString(error)
        assertFalse(store.deleteWithFile("1", error))
        assertEquals("other", other.readText())
    }

    private fun save(path: String) = store.markCompleted("1", path, "series", "s", "volume", 2, 32, 64, 300)
}
