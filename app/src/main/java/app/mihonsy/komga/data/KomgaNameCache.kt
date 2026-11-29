package app.mihonsy.komga.data

import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.BookMetadataDto
import app.mihonsy.komga.data.model.MediaDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import tachiyomi.domain.history.model.LocalHistoryItem

/** Preserve the catalogue fields alongside the original local names, so either display mode works offline. */
internal object KomgaNameCache {
    private const val KEY = "komgaCatalog"
    private fun JsonObject.field(name: String) = ((get(KEY) as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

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
            book.metadata.title?.trim()?.takeIf(String::isNotEmpty)?.let { put("title", it) }
            book.seriesTitle?.trim()?.takeIf(String::isNotEmpty)?.let { put("seriesTitle", it) }
            book.metadata.number?.trim()?.takeIf(String::isNotEmpty)?.let { put("number", it) }
            book.number?.takeIf { it > 0 }?.let { put("ordinal", it) }
            book.media.pagesCount.takeIf { it > 0 }?.let { put("pages", it) }
        }
        return JsonObject(memo + (KEY to compact))
    }

    fun hasCatalog(row: LocalHistoryItem) = KEY in row.chapterMemo && KEY in row.mangaMemo

    fun localSeries(row: LocalHistoryItem) = SeriesDto(
        id = "", name = row.mangaTitle, url = row.mangaMemo.field("url"),
        metadata = SeriesMetadataDto(title = row.mangaMemo.field("title") ?: row.chapterMemo.field("seriesTitle")),
    )

    fun localBook(row: LocalHistoryItem) = BookDto(
        id = row.chapterUrl.substringAfterLast('/'), name = row.chapterName,
        number = row.chapterMemo.field("ordinal")?.toIntOrNull(),
        seriesTitle = localSeries(row).let { it.metadata.title ?: it.name },
        metadata = BookMetadataDto(title = row.chapterMemo.field("title"), number = row.chapterMemo.field("number")),
        media = MediaDto(pagesCount = row.chapterMemo.field("pages")?.toIntOrNull() ?: row.totalPages),
    )
}
