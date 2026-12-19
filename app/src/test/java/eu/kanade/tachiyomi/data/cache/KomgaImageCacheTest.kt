package eu.kanade.tachiyomi.data.cache

import android.content.Context
import app.mihonsy.komga.data.KomgaFileVersion
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.storage.DiskUtil
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.MediaType
import okhttp3.ResponseBody
import okio.Buffer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter

@OptIn(ExperimentalCoroutinesApi::class)
class KomgaImageCacheTest {
    @TempDir
    lateinit var cacheDir: File

    private fun withCache(megabytes: Int = 8, test: (ChapterCache) -> Unit) {
        Dispatchers.setMain(StandardTestDispatcher())
        try {
            val context = mockk<Context> { every { cacheDir } returns this@KomgaImageCacheTest.cacheDir }
            val preferences = mockk<ReaderPreferences>()
            every { preferences.cacheSize } returns mockk {
                every { get() } returns megabytes.toString()
                every { changes() } returns emptyFlow()
            }
            test(ChapterCache(context, Json, preferences))
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun interruptedTransfersNeverPublishBytesAndTheSameKeyCanBeRetried() = withCache { cache ->
        val key = "book/0"
        assertThrows(IOException::class.java) {
            cache.putReaderImageToCache(key, body("ab", 3), { it }, {})
        }
        assertFalse(cache.isImageInCache(key))

        var checks = 0
        assertThrows(CancellationException::class.java) {
            cache.putReaderImageToCache(key, body("abc", 3), { it }) {
                if (++checks == 2) throw CancellationException("Page left the window")
            }
        }
        assertFalse(cache.isImageInCache(key))

        cache.putReaderImageToCache(key, body("abc", 3), { it }, {})
        assertEquals("abc", cache.getImageFile(key).readText())
    }

    private val chapter = Chapter.create().copy(mangaId = 1, url = "a/komga://book/a/7")
    private val snapshot = CachedPageList(listOf(Page(0, "image", "image")), "current", KomgaFileVersion("v2"))

    @Test
    fun activePageListSurvivesRepeatedEvictionsWhileIdleAccountAndOldImagesLeave() = withCache(1) { cache ->
        val idle = chapter.copy(url = "b/komga://book/b/7")
        cache.putPageSnapshot(chapter, snapshot)
        cache.putPageSnapshot(idle, snapshot.copy(imageGeneration = "idle"))
        val bytes = "x".repeat(600 * 1024)
        repeat(5) { index ->
            cache.touchPageSnapshot(chapter)
            cache.putReaderImageToCache("current/$index", body(bytes, bytes.length.toLong()), { it }, {})
        }
        // A page-list write flushes pending trims so these checks do not depend on worker timing.
        cache.putPageListToCache(chapter.copy(url = "flush"), emptyList())
        assertThrows(IOException::class.java) { cache.getPageSnapshot(idle) }
        assertFalse(cache.isImageInCache("current/3"))
        assertTrue(cache.isImageInCache("current/4"))
        val active = cache.getPageSnapshot(chapter)
        assertEquals(snapshot.imageGeneration, active.imageGeneration)
        assertEquals(snapshot.fileVersion, active.fileVersion)
    }

    @Test
    fun imageHitRefreshesRecencyAndAnOrphanFileIsNotACacheHit() = withCache(1) { cache ->
        val bytes = "x".repeat(400 * 1024)
        fun write(key: String) = cache.putReaderImageToCache(key, body(bytes, bytes.length.toLong()), { it }, {})
        write("first")
        write("second")
        assertTrue(cache.isImageInCache("first"))
        write("third")
        cache.putPageListToCache(chapter, emptyList())
        assertTrue(cache.isImageInCache("first"))
        assertTrue(cache.isImageInCache("third"))
        assertFalse(cache.isImageInCache("second"))
        cache.getImageFile("second").writeText("orphan")
        assertFalse(cache.isImageInCache("second"))
    }

    @Test
    fun touchNeverRestoresAnEvictedListOrReplacesANewerEdition() = withCache { cache ->
        cache.putPageSnapshot(chapter, snapshot.copy(imageGeneration = "previous"))
        cache.putPageSnapshot(chapter, snapshot)
        cache.touchPageSnapshot(chapter)
        assertEquals("current", cache.getPageSnapshot(chapter).imageGeneration)
        cache.clear()
        cache.touchPageSnapshot(chapter)
        assertThrows(IOException::class.java) { cache.getPageSnapshot(chapter) }
    }

    @Test
    fun touchIgnoresCacheFailuresButPropagatesCancellation() = withCache { cache ->
        mockkObject(DiskUtil) {
            every { DiskUtil.hashKeyForDisk(any()) } throws IOException("unavailable")
            cache.touchPageSnapshot(chapter)
            every { DiskUtil.hashKeyForDisk(any()) } throws CancellationException()
            assertThrows(CancellationException::class.java) { cache.touchPageSnapshot(chapter) }
        }
    }

    private fun body(text: String, size: Long) = object : ResponseBody() {
        private val bytes = Buffer().writeUtf8(text)
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = size
        override fun source() = bytes
    }
}
