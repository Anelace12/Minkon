package app.mihonsy.komga.data.download

import android.util.Log
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaDbBridge
import com.hippo.unifile.UniFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import mihon.core.common.archive.indexedArchiveHandle
import tachiyomi.core.common.util.system.ImageUtil
import eu.kanade.tachiyomi.R
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Komga 单本下载器（MVP）。
 *
 * 参考 Komelia BookDownloadService，但用 Komga 模型、不引入离线元数据库：
 * KomihoV2 联网为主，下载 = 预缓存整本 CBZ 以便离线阅读。
 *
 * 下载单元 = Book（本）；下载方式 = GET /books/{id}/file 整本 CBZ 流式落盘。
 *
 * 用 callbackFlow 而非 flow{}：进度 emit 发生在 getBookFile 的 Dispatchers.IO 内部，
 * 若用 flow{} 直接 emit 会触发 "Flow invariant is violated"（emit 与 collect 上下文不一致）。
 * callbackFlow 的 send 跨上下文安全，由 channel 负责上下文切换。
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
    ): Flow<KomgaDownloadEvent> = callbackFlow {
        var partial: UniFile? = null
        var committedTarget: UniFile? = null
        try {
            store.markQueued(bookId)
            send(KomgaDownloadEvent.Queued(bookId))
            val root = store.downloadRoot()
            val dir = root.findFile(sanitize(seriesName)) ?: root.createDirectory(sanitize(seriesName))
                ?: throw IOException("无法创建下载目录")
            // A unique final name protects an existing completed CBZ during a retry.
            val fileName = "${if (number > 0) "${String.format("%03d", number)}_" else ""}${sanitize(bookId)}_${UUID.randomUUID()}.cbz"
            // 单本下载也顺手缓存系列封面（离线显示真实封面）。
            if (!seriesId.isBlank() && coverUrl != null) {
                runCatching {
                    val coverDir = File(store.root, "_covers")
                    coverDir.mkdirs()
                    val coverFile = File(coverDir, "$seriesId.jpg")
                    if (!coverFile.exists()) {
                        val bytes = client.downloadBytes(coverUrl)
                        if (bytes.isNotEmpty()) coverFile.writeBytes(bytes)
                    }
                }.onFailure { Log.w("KomgaDL", "单本封面缓存失败：${it.message}") }
            }

            partial = dir.createFile("book-${UUID.randomUUID()}.part") ?: throw IOException("无法创建临时下载文件")
            client.getBookFile(bookId) { response ->
                val body = requireNotNull(response.body)
                val total = body.contentLength()
                var written = 0L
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
                check(written > 0 && (total < 0 || written == total)) { "下载不完整" }
            }
            // A completed download must be immediately openable with the network disabled.
            val book = client.getBook(bookId)
            check(book.id == bookId)
            val sid = requireNotNull(book.seriesId ?: seriesId.takeIf { it.isNotBlank() })
            val series = client.getSeriesDetail(sid)
            check(series.id == sid)
            val previous = store.getFile(bookId)
            val target = finalizeDownload(partial!!, dir, fileName)
            partial = null
            committedTarget = target
            // Open the final URI, including the SAF copy fallback, with the actual offline reader.
            // Do not replace a known-good index or seed progress until validation succeeds.
            val job = currentCoroutineContext()
            val valid = target.indexedArchiveHandle(store.appContext).use { archive ->
                if (archive.encrypted) return@use false
                val images = archive.useEntries { entries ->
                    entries.filter { it.isFile && ImageUtil.isImage(it.name) {
                        (archive.peek(it.name, 64) ?: byteArrayOf()).inputStream()
                    } }.map { it.name }.toList()
                }
                readableDownload(images, book.media.pagesCount) { name ->
                    job.ensureActive()
                    val preview = ImageUtil.decodeSampled({ archive.getInputStream(name) }, 64)
                    preview?.recycle()
                    preview != null
                }
            }
            if (!valid) throw IOException(store.appContext.getString(R.string.komga_invalid_download))
            job.ensureActive()
            val manga = KomgaDbBridge.ensureManga(client, series)
            KomgaDbBridge.ensureBook(client, manga.id, book)
            job.ensureActive()
            store.markCompleted(bookId, target.uri.toString(), seriesName, sid, bookName, number)
            committedTarget = null
            if (previous?.uri != target.uri) runCatching { previous?.delete() }
            send(KomgaDownloadEvent.Completed(bookId, target.uri.toString()))
        } catch (e: CancellationException) {
            runCatching { if (store.getStatus(bookId)?.status == "queued") store.remove(bookId) }
            throw e
        } catch (e: Exception) {
            runCatching { store.markError(bookId, e.message.orEmpty()) }
            send(KomgaDownloadEvent.Error(bookId, e.message ?: e.toString()))
        } finally {
            committedTarget?.delete()
            partial?.delete()
        }
        close()
    }.flowOn(Dispatchers.IO)

    private fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "series"

    private fun finalizeDownload(partial: UniFile, dir: UniFile, name: String): UniFile {
        if (partial.renameTo(name)) {
            return dir.findFile(name)?.takeIf { it.isFile } ?: throw IOException("无法定位保存的下载文件")
        }
        val target = dir.createFile(name) ?: throw IOException("无法保存下载文件")
        try {
            partial.openInputStream().use { input ->
                target.openOutputStream().use { output -> input.copyTo(output) }
            }
            if (target.length() != partial.length()) throw IOException("下载文件复制不完整")
            if (!partial.delete()) throw IOException("无法清理临时下载文件")
            return target
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }


}

internal fun readableDownload(names: List<String>, expected: Int, canDecode: (String) -> Boolean): Boolean =
    names.isNotEmpty() && (expected <= 0 || names.size == expected) &&
        names.distinct().size == names.size && names.all(canDecode)

sealed interface KomgaDownloadEvent {
    val bookId: String

    data class Queued(override val bookId: String) : KomgaDownloadEvent
    data class Progress(override val bookId: String, val total: Long, val done: Long) : KomgaDownloadEvent
    data class Completed(override val bookId: String, val path: String = "") : KomgaDownloadEvent
    data class Error(override val bookId: String, val message: String) : KomgaDownloadEvent
    data class Canceled(override val bookId: String) : KomgaDownloadEvent
}

/** UI 层使用的下载状态（由 downloadBook Flow + KomgaDownloadStore 推算）。 */
enum class DownloadUiState { NONE, QUEUED, DOWNLOADING, DOWNLOADED, ERROR }
