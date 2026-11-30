package eu.kanade.tachiyomi.data.cache

import android.content.Context
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.mockk.every
import io.mockk.mockk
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class KomgaImageCacheTest {
    @TempDir
    lateinit var cacheDir: File

    @Test
    fun interruptedTransfersNeverPublishBytesAndTheSameKeyCanBeRetried() {
        Dispatchers.setMain(StandardTestDispatcher())
        try {
            val context = mockk<Context> { every { cacheDir } returns this@KomgaImageCacheTest.cacheDir }
            val preferences = mockk<ReaderPreferences>()
            every { preferences.cacheSize } returns mockk {
                every { get() } returns "8"
                every { changes() } returns emptyFlow()
            }
            val cache = ChapterCache(context, Json, preferences)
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
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun body(text: String, size: Long) = object : ResponseBody() {
        private val bytes = Buffer().writeUtf8(text)
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = size
        override fun source() = bytes
    }
}
