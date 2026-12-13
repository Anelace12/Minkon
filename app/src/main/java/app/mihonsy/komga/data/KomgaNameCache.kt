package app.mihonsy.komga.data

import app.mihonsy.komga.ui.KomgaTitles
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import tachiyomi.domain.history.model.LocalHistoryItem

/** The archive can change while book ID, image URLs and page count stay identical.
 * Book metadata and read-progress timestamps do not identify the file. */
@Serializable
internal data class KomgaFileVersion(
    val hash: String? = null,
    val modified: String? = null,
    val bytes: Long? = null,
) {
    fun requiresRefresh(previous: KomgaFileVersion?): Boolean {
        if (previous == null) return true
        // A server may compute the hash asynchronously or omit it in a partial response.
        if (hash != null) return hash != previous.hash
        if (modified != null && previous.modified != null && modified != previous.modified) return true
        if (bytes != null && previous.bytes != null && bytes != previous.bytes) return true
        return previous.hash == null && previous.modified == null && modified != null
    }

    companion object {
        fun from(book: BookDto) = of(book.fileHash, book.fileLastModified, book.sizeBytes)

        fun of(hash: String?, modified: String?, bytes: Long?) = KomgaFileVersion(
            hash?.trim()?.takeIf { it.isNotEmpty() },
            modified?.trim()?.takeIf { it.isNotEmpty() },
            bytes?.takeIf { it > 0 },
        ).takeIf { it.hash != null || it.modified != null || it.bytes != null }
    }
}

/** Preserve the catalogue fields alongside the original local names, so either display mode works offline. */
internal object KomgaNameCache {
    private const val KEY = "komgaCatalog"
    private fun JsonObject.field(name: String) = ((get(KEY) as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

    internal fun pageCount(memo: JsonObject): Int = memo.field("pages")?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    fun fileVersion(memo: JsonObject) = KomgaFileVersion.of(
        memo.field("fileHash"), memo.field("fileLastModified"), memo.field("sizeBytes")?.toLongOrNull(),
    )

    fun series(memo: JsonObject, metadata: SeriesMetadataDto?, url: String?): JsonObject {
        if (metadata == null) return memo // The fast open path may only have a book summary.
        val compact = buildJsonObject {
            metadata.title?.trim()?.takeIf(String::isNotEmpty)?.let { put("title", it) }
            (url ?: memo.field("url"))?.let { put("url", it) }
        }
        return JsonObject(memo + (KEY to compact))
    }

    fun book(memo: JsonObject, book: BookDto, catalogAvailable: Boolean = true): JsonObject {
        if (!catalogAvailable) return memo
        val compact = buildJsonObject {
            // Keep the actual archive basename (including its extension), never its path, query or credentials.
            (fileLeaf(book.url, encodedPath = true) ?: storedLabel(memo.field("fileName")))?.let { put("fileName", it) }
            book.metadata.title?.trim()?.takeIf(String::isNotEmpty)?.let { put("title", it) }
            book.seriesTitle?.trim()?.takeIf(String::isNotEmpty)?.let { put("seriesTitle", it) }
            book.metadata.number?.trim()?.takeIf(String::isNotEmpty)?.let { put("number", it) }
            book.number?.takeIf { it > 0 }?.let { put("ordinal", it) }
            book.media.pagesCount.takeIf { it > 0 }?.let { put("pages", it) }
            val version = KomgaFileVersion.from(book)
            version?.hash?.let { put("fileHash", it) }
            version?.modified?.let { put("fileLastModified", it) }
            version?.bytes?.let { put("sizeBytes", it) }
        }
        return JsonObject(memo + (KEY to compact))
    }

    data class ReaderTitles(val series: String?, val book: String?)

    /** Visible reader labels only. The book's internal komga:// URL is an id and is never a filename. */
    fun readerTitles(
        seriesName: String?,
        bookName: String?,
        seriesMemo: JsonObject?,
        bookMemo: JsonObject?,
        useMetadata: Boolean,
    ): ReaderTitles {
        val folder = fileLeaf(seriesMemo?.field("url"), encodedPath = true) ?: storedLabel(seriesName)
        val file = storedLabel(bookMemo?.field("fileName")) ?: storedLabel(bookName)
        val catalogSeries = storedLabel(seriesMemo?.field("title")) ?: storedLabel(bookMemo?.field("seriesTitle"))
        val catalogBook = storedLabel(bookMemo?.field("title"))
        val seriesLabel = catalogSeries ?: folder
        val bookLabel = if (useMetadata && (catalogBook ?: file) != null) {
            val book = BookDto(
                id = "", name = file.orEmpty(), number = bookMemo?.field("ordinal")?.toIntOrNull(),
                metadata = BookMetadataDto(title = catalogBook ?: file, number = bookMemo?.field("number")),
            )
            KomgaTitles.seriesVolumeLabel(seriesLabel.orEmpty(), book, useMetadata = true, showSeries = false)
        } else catalogBook ?: file
        return if (useMetadata) ReaderTitles(seriesLabel, bookLabel)
        else ReaderTitles(folder ?: catalogSeries, file ?: catalogBook)
    }

    /** For filesystem sources, keep opaque provider ids private and use the persisted display name instead. */
    fun localReaderFile(location: String?, fallback: String?): String? {
        val path = location?.trim().orEmpty()
        val name = when {
            path.startsWith("webdav:") -> {
                val url = if (path.startsWith("webdav://")) path.removePrefix("webdav://").substringAfter('/', "")
                    else path.removePrefix("webdav:")
                fileLeaf(url)
            }
            path.startsWith("smb://") -> rawLeaf(path.removePrefix("smb://").substringAfter('/', ""))
            path.startsWith("115://") -> {
                val parts = path.removePrefix("115://").split('/', limit = 4)
                if (parts.size == 4) KomgaTitles.lastPathSegment(parts[3]) else null
            }
            else -> fileLeaf(path)
        }
        return name ?: storedLabel(fallback)
    }

    private fun rawLeaf(text: String) =
        text.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').trim().takeIf(String::isNotEmpty)

    fun storedLabel(text: String?): String? {
        val label = text?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return if (label.startsWith('/') || label.startsWith('\\') || label.contains("://") ||
            label.startsWith("file:", true) || label.getOrNull(1) == ':' && (label.getOrNull(2) == '\\' || label.getOrNull(2) == '/')
        ) fileLeaf(label) else label
    }

    private fun fileLeaf(location: String?, encodedPath: Boolean = false): String? {
        val path = location?.trim()?.takeIf(String::isNotEmpty) ?: return null
        if (path.startsWith("file:", true) || path.startsWith("http://", true) || path.startsWith("https://", true)) {
            val tail = path.substringAfter(':').substringBefore('?').substringBefore('#')
            val filePath = if (tail.startsWith("//")) tail.drop(2).substringAfter('/', "") else tail
            return KomgaTitles.lastPathSegment(filePath)
        }
        if ("://" in path) return null
        return if (encodedPath) KomgaTitles.lastPathSegment(path) else rawLeaf(path)
    }

    fun hasCatalog(row: LocalHistoryItem) = KEY in row.chapterMemo && KEY in row.mangaMemo

    fun localSeries(row: LocalHistoryItem) = SeriesDto(
        id = "", name = row.mangaTitle, url = row.mangaMemo.field("url"),
        metadata = SeriesMetadataDto(title = row.mangaMemo.field("title") ?: row.chapterMemo.field("seriesTitle")),
    )

    fun localBook(row: LocalHistoryItem) = BookDto(
        id = row.chapterUrl.substringAfterLast('/'), name = row.chapterName, url = row.chapterMemo.field("fileName"),
        number = row.chapterMemo.field("ordinal")?.toIntOrNull(),
        seriesTitle = localSeries(row).let { it.metadata.title ?: it.name },
        metadata = BookMetadataDto(title = row.chapterMemo.field("title"), number = row.chapterMemo.field("number")),
        media = MediaDto(pagesCount = row.chapterMemo.field("pages")?.toIntOrNull() ?: row.totalPages),
    )
}
