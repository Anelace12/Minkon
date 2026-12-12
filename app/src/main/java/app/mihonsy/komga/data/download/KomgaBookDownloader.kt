package app.mihonsy.komga.data.download

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import app.mihonsy.komga.data.KomgaAuthException
import app.mihonsy.komga.data.KomgaException
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.sync.ProgressJournal
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import mihon.core.common.archive.ArchiveHandle
import mihon.core.common.archive.RemoteZipReader
import mihon.core.common.archive.indexedArchiveHandle
import mihon.core.common.archive.isArchiveFormatFailure
import tachiyomi.core.common.util.system.ImageUtil
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

// Downloaders are created independently by the reader, series screen and downloads list.
private val downloadSlots = Semaphore(2)
private val directoryLock = Mutex()
private val pendingCovers = ConcurrentHashMap.newKeySet<File>()

internal suspend fun KomgaDownloadStore.withDownloadSlot(
    bookId: String,
    busy: suspend () -> Unit,
    queued: suspend () -> Unit,
    transfer: suspend () -> Unit,
) = withBook(bookId, busy = { busy() }) {
    // Reserve the book before waiting. Cancellation releases the reservation even if the
    // transfer never starts, without leaving a persisted queue entry.
    queued()
    downloadSlots.withPermit { transfer() }
}

internal suspend fun cacheDownloadCover(file: File, load: suspend () -> ByteArray) {
    if (!pendingCovers.add(file)) return
    try {
        if (file.isFile && file.length() > 0) return
        val bytes = load()
        if (bytes.isEmpty()) return
        val folder = requireNotNull(file.parentFile)
        folder.mkdirs()
        val temp = File.createTempFile("cover-", ".part", folder)
        try {
            temp.writeBytes(bytes)
            currentCoroutineContext().ensureActive()
            if (!temp.renameTo(file)) throw IOException("无法保存封面")
        } finally {
            temp.delete()
        }
    } finally {
        pendingCovers.remove(file)
    }
}

/**
 * Komga 单本下载器（MVP）。
 *
 * 参考 Komelia BookDownloadService，但用 Komga 模型、不引入离线元数据库：
 * KomihoV2 联网为主，下载 = 预缓存整本 CBZ 以便离线阅读。
 *
 * 下载单元 = Book（本）；下载方式 = GET /books/{id}/file 整本 CBZ 流式落盘。
 *
 * 用 channelFlow 而非 flow{}：进度 emit 发生在 getBookFile 的 Dispatchers.IO 内部，
 * 若用 flow{} 直接 emit 会触发 "Flow invariant is violated"（emit 与 collect 上下文不一致）。
 * channelFlow 的 send 跨上下文安全，由 channel 负责上下文切换。
 */
class KomgaBookDownloader(
    private val client: KomgaApiClient,
    private val store: KomgaDownloadStore,
) {
    init {
        require(store.partition == client.readerScope) { "Download source does not match the client" }
    }

    fun downloadBook(
        bookId: String,
        seriesName: String,
        seriesId: String = "",
        bookName: String = "",
        number: Int = 0,
        coverUrl: String? = null,
        replacing: KomgaDownloadEntry? = null,
    ): Flow<KomgaDownloadEvent> = channelFlow<KomgaDownloadEvent> {
        if (!validDownloadId(bookId) || (seriesId.isNotBlank() && !validDownloadId(seriesId))) {
            send(KomgaDownloadEvent.Error(bookId, R.string.komga_invalid_download))
            return@channelFlow
        }
        store.withDownloadSlot(
            bookId,
            busy = { send(KomgaDownloadEvent.Error(bookId, R.string.ui_download_busy)) },
            queued = { send(KomgaDownloadEvent.Queued(bookId)) },
        ) {
            // The confirmation applies to exactly one version, including the absence
            // of a copy for a first download. Another screen may have just finished.
            if (store.getStatus(bookId)?.takeIf { it.status == "completed" } != replacing) {
                send(KomgaDownloadEvent.Error(bookId, R.string.download_record_changed))
            } else {
                transfer(bookId, seriesName, seriesId, bookName, number, coverUrl)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun checkDownload(valid: Boolean) {
        if (!valid) throw DownloadFailure(R.string.komga_invalid_download)
    }

    // SAF providers may add "(1)" on concurrent creates. Only serialize directory lookup
    // and creation, never file transfer, network requests or image validation.
    private suspend fun seriesDirectory(name: String): UniFile = directoryLock.withLock {
        val root = store.downloadRoot()
        if (root.name != store.partition) throw IOException("无法定位下载目录")
        val folder = sanitize(name)
        (root.findFile(folder) ?: root.createDirectory(folder))?.takeIf { it.isDirectory && it.name == folder }
            ?: throw IOException("无法创建下载目录")
    }

    private suspend fun ProducerScope<KomgaDownloadEvent>.transfer(
        bookId: String,
        seriesName: String,
        seriesId: String,
        bookName: String,
        number: Int,
        coverUrl: String?,
    ) {
        var partial: UniFile? = null
        var committedTarget: UniFile? = null
        try {
            val previous = store.markQueued(bookId)
            val dir = seriesDirectory(seriesName)
            // A unique final name protects an existing completed CBZ during a retry.
            val fileName = "${if (number > 0) "${String.format("%03d", number)}_" else ""}${sanitize(bookId)}_${UUID.randomUUID()}.cbz"
            partial = dir.createFile("book-${UUID.randomUUID()}.part") ?: throw IOException("无法创建临时下载文件")
            var written = 0L
            client.getBookFile(bookId) { response ->
                checkDownload(response.code == 200)
                val body = requireNotNull(response.body)
                val total = body.contentLength()
                var reported = 0L
                val buffer = ByteArray(64 * 1024)
                body.byteStream().use { input ->
                    partial!!.openOutputStream().buffered().use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            written += count
                            if (written - reported >= 512 * 1024L || written == total) {
                                send(KomgaDownloadEvent.Progress(bookId, if (total > 0) total else 0, written))
                                reported = written
                            }
                        }
                    }
                }
                checkDownload(written > 0 && (total < 0 || written == total))
            }
            // A manual mark can be confirmed after the GET but before all pages finish decoding.
            val journal = ProgressJournal(store.appContext)
            val path = journal.withCatalogueRead(client.bookUrl("")) { request ->
                // A completed download must be immediately openable with the network disabled.
                val book = client.getBook(bookId, cancelThroughBody = true)
                checkDownload(book.matchesDownload(bookId, seriesId, previous, written))
                val sid = requireNotNull(book.seriesId)
                val series = client.getSeriesDetail(sid)
                checkDownload(series.id == sid)
                val expectedPages = expectedDownloadPages(book.media.pagesCount, previous != null) {
                    client.getBookPages(bookId, cancelThroughBody = true).size
                } ?: throw DownloadFailure(R.string.komga_invalid_download)
                val target = finalizeDownload(partial!!, dir, fileName)
                partial = null
                committedTarget = target
                // Open the final URI, including the SAF copy fallback, with the actual offline reader.
                // Do not replace a known-good index or seed progress until validation succeeds.
                val job = currentCoroutineContext()
                val savedBytes = target.length()
                checkDownload(savedBytes <= 0 || savedBytes == written)
                val pageCount = target.indexedArchiveHandle(store.appContext).use { archive ->
                    checkDownload(!archive.encrypted)
                    val files = archive.useEntries { entries -> entries.filter { it.isFile }.map { it.name }.toList() }
                    if (previous != null && archive is RemoteZipReader) {
                        checkDownload(matchesZipIndex(target.openInputStream(), files, archive) { job.ensureActive() })
                    }
                    val images = files.filter(archive::isDownloadImage)
                    val valid = readableDownload(images, expectedPages) { name ->
                        job.ensureActive()
                        val preview = ImageUtil.decodeSampled({ archive.getInputStream(name) }, 64)
                        preview?.recycle()
                        preview != null
                    }
                    checkDownload(valid)
                    images.size
                }
                job.ensureActive()
                if (seriesId.isNotBlank() && coverUrl != null) {
                    runCatching {
                        cacheDownloadCover(store.coverFile(sid)) { client.downloadBytes(coverUrl) }
                    }.onFailure {
                        if (it is CancellationException) throw it
                        Log.w("KomgaDL", "单本封面缓存失败：${it.javaClass.simpleName}")
                    }
                }
                job.ensureActive()
                val manga = KomgaDbBridge.ensureManga(client, series)
                KomgaDbBridge.ensureBook(client, manga.id, book, request = request)
                job.ensureActive()
                val path = target.uri.toString()
                store.markCompleted(
                    bookId, path, series.name.ifBlank { seriesName }, sid, book.name.ifBlank { bookName },
                    number = book.number?.takeIf { it > 0 } ?: number,
                    totalBooks = series.booksCount.coerceAtLeast(0),
                    pageCount = pageCount,
                    total = written,
                )
                committedTarget = null
                path
            }
            previous?.path?.takeIf { it.isNotBlank() && it != path }?.let(store::deleteCopy)
            send(KomgaDownloadEvent.Completed(bookId, path))
        } catch (e: CancellationException) {
            runCatching { store.cancelQueued(bookId) }
            throw e
        } catch (e: Exception) {
            runCatching { store.markError(bookId) }
            Log.w("KomgaDL", "下载未完成：${e.javaClass.simpleName}")
            send(KomgaDownloadEvent.Error(bookId, downloadFailureReason(e)))
        } finally {
            runCatching { committedTarget?.delete() }
            runCatching { partial?.delete() }
        }
    }

    private fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "series"

    private suspend fun finalizeDownload(partial: UniFile, dir: UniFile, name: String): UniFile {
        if (partial.renameTo(name)) {
            return dir.findFile(name)?.takeIf { it.isFile } ?: throw IOException("无法定位保存的下载文件")
        }
        val target = dir.createFile(name) ?: throw IOException("无法保存下载文件")
        try {
            partial.openInputStream().use { input ->
                target.openOutputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (target.length() != partial.length()) throw IOException("下载文件复制不完整")
            if (!partial.delete()) throw IOException("无法清理临时下载文件")
            return target
        } catch (error: Exception) {
            runCatching { target.delete() }
            throw error
        }
    }
}

private fun ArchiveHandle.isDownloadImage(name: String) =
    ImageUtil.isImage(name) { (peek(name, 32) ?: byteArrayOf()).inputStream() }

internal fun UniFile.hasDownloadedPages(context: Context, expected: Int): Boolean = try {
    indexedArchiveHandle(context).use { archive ->
        !archive.encrypted && archive.useEntries { files ->
            matchesDownloadPages(expected, files.count { it.isFile && archive.isDownloadImage(it.name) })
        }
    }
} catch (failure: IOException) {
    if (!failure.isArchiveFormatFailure()) throw failure
    false
}

// The indexed reader keys entries by name. Before replacing an existing copy, verify
// the physical entries too, including their CRCs, without loading a second book into memory.
internal fun matchesZipIndex(
    input: InputStream,
    files: List<String>,
    archive: RemoteZipReader,
    checkActive: () -> Unit,
): Boolean {
    val remaining = files.toMutableSet()
    return try {
        ZipInputStream(input.buffered()).use { zip ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkActive()
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory && !remaining.remove(entry.name)) return false
                while (zip.read(buffer) >= 0) checkActive()
                // A data descriptor can supply the final size and CRC at the end of the stream.
                if (!entry.isDirectory && !archive.matchesPhysicalEntry(entry)) return false
            }
            remaining.isEmpty()
        }
    } catch (_: IOException) {
        false
    }
}

internal fun BookDto.matchesDownload(
    requestedId: String,
    requestedSeries: String,
    previous: KomgaDownloadEntry?,
    written: Long,
): Boolean {
    val sid = seriesId ?: return false
    return !deleted && id == requestedId && validDownloadId(sid) &&
        (requestedSeries.isBlank() || sid == requestedSeries) &&
        (previous?.seriesId.isNullOrBlank() || sid == previous.seriesId) &&
        written > 0 && ((sizeBytes ?: 0L) <= 0L || sizeBytes == written)
}

// A readable cover alone is insufficient evidence for discarding the previous book.
internal inline fun expectedDownloadPages(catalog: Int, replacing: Boolean, fetchCount: () -> Int): Int? =
    if (catalog > 0 || !replacing) catalog else fetchCount().takeIf { it > 0 }

internal fun readableDownload(names: List<String>, expected: Int, canDecode: (String) -> Boolean): Boolean =
    names.isNotEmpty() && (expected <= 0 || names.size == expected) &&
        names.distinct().size == names.size && names.all(canDecode)

internal class DownloadFailure(@StringRes val reason: Int) : IOException()

// Transport and provider exceptions can include server URLs and private file paths.
@StringRes
internal fun downloadFailureReason(error: Exception): Int = when {
    error is DownloadFailure -> error.reason
    error is app.mihonsy.komga.data.KomgaPageListException -> R.string.komga_inconsistent_pages
    error is KomgaAuthException || error is KomgaException && error.statusCode == 401 ->
        R.string.dashboard_connection_invalid
    error is KomgaException && error.statusCode == 403 -> R.string.komga_download_denied
    error is SecurityException -> R.string.dashboard_access_lost
    error is IOException && error.isArchiveFormatFailure() -> R.string.komga_invalid_download
    error is java.net.SocketException || error is java.net.SocketTimeoutException ||
        error is java.net.UnknownHostException || error is KomgaException && (error.statusCode ?: 0) >= 500 ->
        R.string.dashboard_server_unavailable
    else -> R.string.komga_download_error
}

sealed interface KomgaDownloadEvent {
    val bookId: String

    data class Queued(override val bookId: String) : KomgaDownloadEvent
    data class Progress(override val bookId: String, val total: Long, val done: Long) : KomgaDownloadEvent
    data class Completed(override val bookId: String, val path: String = "") : KomgaDownloadEvent
    data class Error(override val bookId: String, @StringRes val reason: Int) : KomgaDownloadEvent
    data class Canceled(override val bookId: String) : KomgaDownloadEvent
}

/** UI 层使用的下载状态（由 downloadBook Flow + KomgaDownloadStore 推算）。 */
enum class DownloadUiState { NONE, QUEUED, DOWNLOADING, DOWNLOADED, UNAVAILABLE, ERROR }
