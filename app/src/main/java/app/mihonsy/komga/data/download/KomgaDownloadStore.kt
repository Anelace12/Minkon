package app.mihonsy.komga.data.download

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.core.net.toUri
import app.mihonsy.komga.data.storage.MinkonFolder
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.URI

@Serializable
data class KomgaDownloadEntry(
    val status: String, // queued | completed | error
    val path: String = "",
    val total: Long = 0L,
    val seriesName: String = "",
    val seriesId: String = "",
    val bookName: String = "",   // 下载时写入，避免离线反查 DB
    val number: Int = 0,         // Komga book 序号，用于文件名补零与排序
    val totalBooks: Int = 0,
    val pageCount: Int = 0,
    val recheckPages: Boolean = false,
    val completedAt: Long = 0L, // 下载完成时间戳(ms)，用于排序
)

internal data class LocalDownload(val file: UniFile, val changed: Boolean)

// A SAF provider can return zero or a negative number for an unknown file size.
// In that case we still check the actual archive directory before resuming a page.
internal fun KomgaDownloadEntry.matchesLength(length: Long) = when {
    length <= 0 -> path.startsWith("content://")
    total > 0 -> length == total
    else -> true
}

internal fun matchesDownloadPages(expected: Int, actual: Int): Boolean =
    actual > 0 && (expected <= 0 || actual == expected)

/** 系列级下载元信息（封面路径 + 总数），与 book entry 分开存。 */
@Serializable
data class KomgaSeriesMeta(
    val seriesId: String = "",
    val seriesName: String = "",
    val coverPath: String = "",
    val totalBooks: Int = 0,
)

/**
 * 已下载书籍的本地索引（持久化）。
 *
 * 只持久化终态/可恢复态（queued / completed / error）+ 本地路径；
 * 下载进度（Progress）不写 SP，避免高频 IO。
 * MVP 用 SharedPreferences（与 Mihon DownloadStore 一致）。
 */
class KomgaDownloadStore(
    internal val appContext: Context,
    val partition: String,
) {
    // Opening a book checks the index and stored path without needing the download directory.
    val root by lazy { File(appContext.getExternalFilesDir(null), "komga/$partition") }
    fun coverFile(seriesId: String): File {
        // Do not interpret a legacy series identifier as a filesystem path.
        val name = seriesId.replace('/', '_').replace('\\', '_')
        return File(root, "_covers/$name.jpg")
    }

    // Every activity has its own store. A persisted "queued" row may outlive a process.
    val activeBookIds: Flow<Set<String>> = active.map { tasks ->
        tasks.mapNotNullTo(mutableSetOf()) { (owner, id) -> id.takeIf { owner == partition } }
    }.distinctUntilChanged()

    fun isActive(bookId: String): Boolean = (partition to bookId) in active.value

    internal inline fun <T> withBook(bookId: String, busy: () -> T, action: () -> T): T {
        val key = partition to bookId
        while (true) {
            val current = active.value
            if (key in current) return busy()
            if (active.compareAndSet(current, current + key)) break
        }
        return try {
            action()
        } finally {
            active.update { it - key }
        }
    }

    /** New downloads live under the selected Minkon root; legacy entries keep their old paths. */
    fun downloadRoot(): UniFile {
        val parent = MinkonFolder.downloadDir(appContext)
        if (parent == null) {
            if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) throw IOException("无法创建下载目录")
            return requireNotNull(UniFile.fromFile(root))
        }
        return (parent.findFile(partition) ?: parent.createDirectory(partition))?.takeIf { it.isDirectory }
            ?: throw IOException("无法创建下载目录")
    }

    fun fileFor(path: String): UniFile? = if (path.startsWith("content://") || path.startsWith("file://")) {
        UniFile.fromUri(appContext, path.toUri())
    } else {
        UniFile.fromFile(File(path))
    }

    internal fun localCopy(entry: KomgaDownloadEntry?): LocalDownload? {
        if (entry?.status != "completed" || entry.path.isBlank()) return null
        return try {
            val file = fileFor(entry.path)?.takeIf { it.isFile && it.canRead() } ?: return null
            val changed = !entry.matchesLength(file.length()) ||
                (entry.recheckPages && !file.hasDownloadedPages(appContext, entry.pageCount))
            LocalDownload(file, changed)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Missing grants and transient storage failures are not evidence of corruption.
            null
        }
    }

    // Remember a same-size mismatch after the reader closes. Only that copy needs a
    // directory probe next time, so a restored file can be used without downloading it again.
    internal fun flagMissingPages(bookId: String, expected: KomgaDownloadEntry) = synchronized(prefs) {
        if (!expected.recheckPages && expected.status == "completed" && getStatus(bookId) == expected) {
            put(bookId, expected.copy(recheckPages = true))
        }
    }

    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("komga_downloads_$partition", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun getStatus(bookId: String): KomgaDownloadEntry? {
        val raw = prefs.getString(bookId, null) ?: return null
        return runCatching { json.decodeFromString<KomgaDownloadEntry>(raw) }.getOrNull()
    }

    fun isDownloaded(bookId: String): Boolean = localCopy(getStatus(bookId))?.changed == false

    internal fun downloadState(entry: KomgaDownloadEntry?): DownloadUiState = when (entry?.status) {
        "completed" -> if (localCopy(entry)?.changed == false) DownloadUiState.DOWNLOADED else DownloadUiState.UNAVAILABLE
        "error", "queued" -> DownloadUiState.ERROR
        else -> DownloadUiState.NONE
    }

    fun getPath(bookId: String): String? =
        getStatus(bookId)?.takeIf { it.status == "completed" }?.path

    fun allDownloaded(): Map<String, KomgaDownloadEntry> {
        val out = mutableMapOf<String, KomgaDownloadEntry>()
        prefs.all.forEach { (k, v) ->
            if (v is String) {
                runCatching { json.decodeFromString<KomgaDownloadEntry>(v) }
                    .getOrNull()
                    ?.let { if (it.status == "completed") out[k] = it }
            }
        }
        return out
    }

    internal fun markQueued(bookId: String): KomgaDownloadEntry? = synchronized(prefs) {
        val previous = getStatus(bookId)
        if (previous?.status == "completed") return@synchronized previous
        // A future or damaged index is not an empty slot.
        if (previous?.status != "queued" && previous?.status != "error" && prefs.contains(bookId)) throw indexError()
        put(bookId, KomgaDownloadEntry("queued"))
        null
    }

    internal fun cancelQueued(bookId: String) = synchronized(prefs) {
        if (getStatus(bookId)?.status == "queued") write(bookId, null)
    }

    internal fun markCompleted(
        bookId: String,
        path: String,
        seriesName: String,
        seriesId: String,
        bookName: String,
        number: Int,
        totalBooks: Int,
        pageCount: Int,
        total: Long,
    ) = put(
        bookId,
        KomgaDownloadEntry(
            "completed",
            path,
            seriesName = seriesName,
            seriesId = seriesId,
            bookName = bookName,
            number = number,
            totalBooks = totalBooks,
            pageCount = pageCount,
            total = total,
            completedAt = System.currentTimeMillis(),
        ),
    )

    internal fun markError(bookId: String) = synchronized(prefs) {
        if (getStatus(bookId)?.status == "queued") put(bookId, KomgaDownloadEntry("error"))
    }

    fun getSeriesMeta(seriesId: String): KomgaSeriesMeta? {
        val raw = prefs.getString("series_meta:$seriesId", null) ?: return null
        return runCatching { json.decodeFromString<KomgaSeriesMeta>(raw) }.getOrNull()
    }

    /** Delete only the copy shown to the user. Never rescan a series to expand a confirmation. */
    fun deleteWithFile(bookId: String, expected: KomgaDownloadEntry): Boolean {
        if (expected.status != "completed" || expected.path.isBlank() || !validDownloadId(bookId)) return false
        return withBook(bookId, busy = { false }) {
            runCatching {
                if (getStatus(bookId) != expected) return@runCatching false
                val raw = prefs.getString(bookId, null) ?: return@runCatching false
                // Check the other rows BEFORE dropping this one. Two simultaneous deletes
                // of a shared copy must not each see the other row already removed.
                val file = deletableCopy(expected.path, bookId) ?: return@runCatching false
                // If persisting the change fails, leave the only readable copy in place.
                write(bookId, null)
                if (!runCatching { file.delete() }.getOrDefault(false)) {
                    write(bookId, raw)
                    return@runCatching false
                }
                val sid = expected.seriesId
                if (validDownloadId(sid) && allDownloaded().values.none { it.seriesId == sid }) {
                    // Legacy metadata may refer to a user folder. Only remove our own cached cover.
                    runCatching { coverFile(sid).delete() }
                    prefs.edit { remove("series_meta:$sid") }
                }
                true
            }.getOrDefault(false)
        }
    }

    internal fun deleteCopy(path: String): Boolean = runCatching {
        // Replacement has already committed its new row. No live row can still own this file.
        deletableCopy(path, null)?.delete() == true
    }.getOrDefault(false)

    private fun deletableCopy(path: String, removing: String?): UniFile? {
        val saf = path.startsWith("content://")
        val file: UniFile
        val sameCopy: (String) -> Boolean
        if (saf) {
            val uri = path.toUri()
            if (!DocumentsContract.isTreeUri(uri) || !DocumentsContract.isDocumentUri(appContext, uri)) return null
            val authority = uri.authority ?: return null
            val document = DocumentsContract.getDocumentId(uri)
            // MinkonFolder retains old grants. Resolve the original tree, without creating
            // directories or guessing a hierarchy from the provider's opaque document IDs.
            val tree = DocumentsContract.buildTreeDocumentUri(authority, DocumentsContract.getTreeDocumentId(uri))
            val folder = UniFile.fromUri(appContext, tree)?.findFile("download")?.findFile(partition) ?: return null
            file = fileFor(path) ?: return null
            if (!folder.isDirectory || !ownsDocument(folder, file, uri)) return null
            sameCopy = { other ->
                val alias = other.toUri()
                alias.authority == authority && DocumentsContract.getDocumentId(alias) == document
            }
        } else {
            val local = localDownloadFile(path)
            val canonical = local.canonicalFile
            if (!local.isAbsolute || !canonical.path.startsWith(root.canonicalPath + File.separator)) return null
            file = UniFile.fromFile(local) ?: return null
            sameCopy = { other -> localDownloadFile(other).canonicalFile == canonical }
        }
        if (!file.isFile) return null
        val shared = allDownloaded().any { (id, entry) ->
            id != removing && entry.path.startsWith("content://") == saf && sameCopy(entry.path)
        }
        return file.takeUnless { shared }
    }

    private fun ownsDocument(folder: UniFile, file: UniFile, uri: Uri): Boolean {
        if (Build.VERSION.SDK_INT >= 29 && runCatching {
                DocumentsContract.isChildDocument(appContext.contentResolver, folder.uri, uri)
            }.getOrDefault(false)
        ) return true
        // API 26–28 and providers without isChildDocument: require an exact document
        // match in one of the account's series directories. A title alone is never enough.
        val name = file.name?.takeIf(::validDownloadId) ?: return false
        return folder.listFiles()?.any { it.isDirectory && it.findFile(name)?.uri == uri } == true
    }

    private fun localDownloadFile(path: String) =
        if (path.startsWith("file://")) File(URI(path)) else File(path)

    private fun put(bookId: String, entry: KomgaDownloadEntry) =
        write(bookId, json.encodeToString(entry))

    private fun indexError() = DownloadFailure(R.string.komga_download_index_failed)

    private fun write(bookId: String, value: String?) = synchronized(prefs) {
        val previous = prefs.getString(bookId, null)
        fun commit(raw: String?): Boolean {
            val editor = prefs.edit()
            if (raw == null) editor.remove(bookId) else editor.putString(bookId, raw)
            return editor.commit()
        }
        if (!commit(value)) {
            // Android publishes the in-memory change even when persisting it fails.
            commit(previous)
            throw indexError()
        }
    }

    companion object {
        private val active = MutableStateFlow<Set<Pair<String, String>>>(emptySet())
    }
}

internal fun validDownloadId(id: String) =
    id.isNotBlank() && id != "." && id != ".." && '/' !in id && '\\' !in id && !id.startsWith("series_meta:")
