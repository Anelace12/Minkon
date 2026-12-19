package eu.kanade.tachiyomi.data.cache

import android.content.Context
import android.text.format.Formatter
import app.mihonsy.komga.data.KomgaFileVersion
import com.jakewharton.disklrucache.DiskLruCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.saveTo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import okhttp3.Response
import okhttp3.ResponseBody
import okio.buffer
import okio.sink
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.io.IOException

/** Keep image identity and page order in the same disk entry. Unversioned lists keep
 * using their existing image keys, including when a server is unavailable. */
@Serializable
internal data class CachedPageList(
    val pages: List<Page>,
    val imageGeneration: String? = null,
    val fileVersion: KomgaFileVersion? = null,
)

/**
 * Class used to create chapter cache
 * For each image in a chapter a file is created
 * For each chapter a Json list is created and converted to a file.
 * The files are in format *md5key*.0
 *
 * @param context the application context.
 */
class ChapterCache(
    private val context: Context,
    private val json: Json,
    // SY -->
    readerPreferences: ReaderPreferences,
    // SY <--
) {

    // --> EH
    private val scope = CoroutineScope(Job() + Dispatchers.Main)

    /** Cache class used for cache management.  */
    private val diskCache = setupDiskCache(readerPreferences.cacheSize.get().toLong())
    private val imageWrites = mutableMapOf<String, ImageWrite>()

    init {
        readerPreferences.cacheSize.changes()
            .drop(1)
            .onEach {
                diskCache.maxSize = it.toLong() * 1024 * 1024
            }
            .launchIn(scope)
    }
    // <-- EH

    /**
     * Returns directory of cache.
     */
    private val cacheDir: File = diskCache.directory

    /**
     * Returns real size of directory.
     */
    private val realSize: Long
        get() = DiskUtil.getDirectorySize(cacheDir)

    /**
     * Returns real size of directory in human readable format.
     */
    val readableSize: String
        get() = Formatter.formatFileSize(context, realSize)

    // --> EH
    // Cache size is in MB
    private fun setupDiskCache(cacheSize: Long): DiskLruCache {
        return DiskLruCache.open(
            File(context.cacheDir, "chapter_disk_cache"),
            PARAMETER_APP_VERSION,
            PARAMETER_VALUE_COUNT,
            cacheSize * 1024 * 1024,
        )
    }
    // <-- EH

    /**
     * Get page list from cache.
     *
     * @param chapter the chapter.
     * @return the list of pages.
     */
    fun getPageListFromCache(chapter: Chapter): List<Page> = getPageSnapshot(chapter).pages

    internal fun getPageSnapshot(chapter: Chapter): CachedPageList {
        val payload = diskCache.get(pageListKey(chapter))?.use { it.getString(0) }
            ?: throw IOException("Missing chapter page list")
        return if (payload.trimStart().startsWith("[")) {
            CachedPageList(json.decodeFromString<List<Page>>(payload))
        } else {
            json.decodeFromString<CachedPageList>(payload)
        }
    }

    /** A long read can evict the page list before its images. Refresh its LRU
     * position on IO without reading the JSON or publishing a loader's old edition. */
    internal fun touchPageSnapshot(chapter: Chapter) {
        try {
            diskCache.get(pageListKey(chapter))?.close()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Missing, closed or unavailable cache: the image transfer can still proceed.
        }
    }

    /**
     * Add page list to disk cache.
     *
     * @param chapter the chapter.
     * @param pages list of pages.
     */
    fun putPageListToCache(chapter: Chapter, pages: List<Page>) =
        putPagePayload(chapter, json.encodeToString(pages))

    internal fun putPageSnapshot(chapter: Chapter, snapshot: CachedPageList) =
        putPagePayload(chapter, json.encodeToString(snapshot))

    private fun putPagePayload(chapter: Chapter, cachedValue: String) {
        // Initialize the editor (edits the values for an entry).
        var editor: DiskLruCache.Editor? = null

        try {
            // Get editor from md5 key.
            val key = pageListKey(chapter)
            editor = diskCache.edit(key) ?: return

            // Write chapter urls to cache.
            editor.newOutputStream(0).sink().buffer().use {
                it.write(cachedValue.toByteArray())
                it.flush()
            }

            diskCache.flush()
            editor.commit()
            editor.abortUnlessCommitted()
        } catch (e: Exception) {
            logcat(LogPriority.WARN) { "Failed to put page list to cache error=${e.javaClass.simpleName}" }
            // Ignore.
        } finally {
            editor?.abortUnlessCommitted()
        }
    }

    /**
     * Returns true if image is in cache.
     *
     * @param imageUrl url of image.
     * @return true if in cache otherwise false.
     */
    fun isImageInCache(imageUrl: String): Boolean = hasImageKey(DiskUtil.hashKeyForDisk(imageUrl))

    private fun hasImageKey(key: String): Boolean {
        return try {
            val snapshot = diskCache.get(key) ?: return false
            snapshot.close()
            val fileExists = imageFileForKey(key).exists()
            if (!fileExists) {
                logcat(LogPriority.WARN) { "Image is in journal but file is missing" }
            }
            fileExists
        } catch (_: IOException) {
            false
        }
    }

    /**
     * Get image file from url.
     *
     * @param imageUrl url of image.
     * @return path of image.
     */
    fun getImageFile(imageUrl: String): File = imageFileForKey(DiskUtil.hashKeyForDisk(imageUrl))

    private fun imageFileForKey(key: String): File = File(cacheDir, "$key.0")

    /**
     * Add image to cache.
     *
     * @param imageUrl url of image.
     * @param response http response from page.
     * @throws IOException image error.
     */
    @Throws(IOException::class)
    fun putImageToCache(imageUrl: String, response: Response) {
        // Initialize editor (edits the values for an entry).
        var editor: DiskLruCache.Editor? = null

        try {
            // Get editor from md5 key.
            val key = DiskUtil.hashKeyForDisk(imageUrl)
            editor = diskCache.edit(key) ?: return

            // Get OutputStream and write image with Okio.
            response.body.source().saveTo(editor.newOutputStream(0))

            diskCache.flush()
            editor.commit()
        } finally {
            response.body.close()
            editor?.abortUnlessCommitted()
        }
    }

    // New loaders can start while previous loaders are still unwinding a cancelled body read.
    internal suspend fun <T> withImageWrite(imageUrl: String, write: suspend () -> T): T {
        val entry = synchronized(imageWrites) {
            imageWrites.getOrPut(imageUrl, ::ImageWrite).also { it.users++ }
        }
        try {
            return entry.mutex.withLock { write() }
        } finally {
            synchronized(imageWrites) {
                if (--entry.users == 0) imageWrites.remove(imageUrl)
            }
        }
    }

    internal fun putReaderImageToCache(
        imageUrl: String,
        body: ResponseBody,
        onReadFailure: (IOException) -> IOException,
        checkActive: () -> Unit,
    ) {
        val key = DiskUtil.hashKeyForDisk(imageUrl)
        val editor = diskCache.edit(key)
            ?: throw IOException("Page cache is busy")
        try {
            val source = body.source()
            val expectedSize = body.contentLength()
            var size = 0L
            editor.newOutputStream(0).sink().buffer().use { output ->
                while (true) {
                    checkActive()
                    val count = try {
                        source.read(output.buffer, DEFAULT_BUFFER_SIZE.toLong())
                    } catch (e: IOException) {
                        throw onReadFailure(e)
                    }
                    if (count == -1L) break
                    size += count
                    output.emitCompleteSegments()
                }
            }
            if (size == 0L || (expectedSize >= 0L && expectedSize != size)) {
                throw onReadFailure(IOException("Incomplete page image"))
            }
            checkActive()
            editor.commit()
            if (!hasImageKey(key)) throw IOException("Page cache write failed")
        } finally {
            editor.abortUnlessCommitted()
        }
    }

    private class ImageWrite(val mutex: Mutex = Mutex(), var users: Int = 0)

    fun clear(): Int {
        var deletedFiles = 0
        cacheDir.listFiles()?.forEach {
            if (removeFileFromCache(it.name)) {
                deletedFiles++
            }
        }
        return deletedFiles
    }

    /**
     * Remove file from cache.
     *
     * @param file name of file "md5.0".
     * @return status of deletion for the file.
     */
    private fun removeFileFromCache(file: String): Boolean {
        // Make sure we don't delete the journal file (keeps track of cache)
        if (file == "journal" || file.startsWith("journal.")) {
            return false
        }

        return try {
            // Remove the extension from the file to get the key of the cache
            val key = file.substringBeforeLast(".")
            // Remove file from cache
            diskCache.remove(key)
        } catch (e: Exception) {
            logcat(LogPriority.WARN) { "Failed to remove file from cache error=${e.javaClass.simpleName}" }
            false
        }
    }

    private fun pageListKey(chapter: Chapter): String = DiskUtil.hashKeyForDisk("${chapter.mangaId}${chapter.url}")
}

/** Application cache version.  */
private const val PARAMETER_APP_VERSION = 1

/** The number of values per cache entry. Must be positive.  */
private const val PARAMETER_VALUE_COUNT = 1

/** The maximum number of bytes this cache should use to store.  */
private const val PARAMETER_CACHE_SIZE = 100L * 1024 * 1024
