package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicIntegerArray

@OptIn(ExperimentalCoroutinesApi::class)
class KomgaLoaderIntegrationTest {
    @TempDir lateinit var directory: File

    @Test
    fun migratedCacheMustMatchTheOriginalAccountAndBook() {
        val previous = "komga://book/42"
        val current = "komga://book/alice/42"
        assertEquals("alice/$previous", legacyChapterCacheKey(current, previous, "alice", "alice"))
        assertEquals(null, legacyChapterCacheKey(current, previous, "alice", null))
        assertEquals(null, legacyChapterCacheKey(current, previous, "bob", "bob"))
        assertEquals(null, legacyChapterCacheKey(current, previous, "alice", "bob"))
        assertEquals(null, legacyChapterCacheKey(current, "komga://book/24", "alice", "alice"))
    }

    @Test
    fun visibleTransferPassesSlowPrefetchAndEvictedPageRecoversAfterReconnect() = runBlocking {
        Dispatchers.setMain(StandardTestDispatcher())
        val context = mockk<Context> { every { cacheDir } returns directory }
        val preferences = mockk<ReaderPreferences>()
        every { preferences.cacheSize } returns mockk {
            every { get() } returns "8"
            every { changes() } returns emptyFlow()
        }
        val cache = ChapterCache(context, Json, preferences)
        val chapter = ReaderChapter(mockk<Chapter> { every { url } returns "book" })
        val pages = List(3) { ReaderPage(it).also { page -> page.chapter = chapter } }
        chapter.state = ReaderChapter.State.Loaded(pages)
        val slowStarted = CompletableDeferred<Unit>()
        val releaseSlow = CompletableDeferred<Unit>()
        val attempts = AtomicIntegerArray(3)
        val source = mockk<KomgaSource>()
        every { source.readerPartition } returns "test"
        coEvery { source.transferReaderImage(any(), any(), any()) } coAnswers {
            val index = firstArg<Page>().index
            val attempt = attempts.incrementAndGet(index)
            if (index == 1) {
                slowStarted.complete(Unit)
                releaseSlow.await()
            }
            if (index == 2 && attempt == 2) throw secondArg<(IOException) -> IOException>()(IOException("offline"))
            val response = Response.Builder().request(Request.Builder().url("https://fixture.invalid/").build())
                .protocol(Protocol.HTTP_1_1).code(200).message("OK").body("page-$index-$attempt".toResponseBody()).build()
            response.use { thirdArg<(Response, () -> Unit) -> Unit>()(it) {} }
        }
        val loader = KomgaPageLoader(chapter, source, cache)
        try {
            withTimeout(10_000) {
                loader.select(0)
                slowStarted.await()
                loader.select(2)
                pages[2].statusFlow.first { it == Page.State.Ready }
                assertFalse(releaseSlow.isCompleted)
                assertEquals("page-2-1", pages[2].stream!!.invoke().bufferedReader().use { it.readText() })
                assertTrue(cache.getImageFile("test/book/2").delete())
                assertThrows(CancellationException::class.java) { pages[2].stream!!.invoke() }
                pages[2].statusFlow.first { it is Page.State.Error }
                assertFalse(cache.isImageInCache("test/book/2"))
                assertTrue(loader.retryPageAutomatically(pages[2]))
                pages[2].statusFlow.first { it == Page.State.Ready }
                assertEquals("page-2-3", pages[2].stream!!.invoke().bufferedReader().use { it.readText() })
                assertEquals(3, attempts.get(2))
                assertEquals(1, attempts.get(1))
            }
        } finally {
            loader.recycle()
            releaseSlow.complete(Unit)
            Dispatchers.resetMain()
        }
    }
}
