package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
import java.io.IOException

private const val SEARCH_SIZE = 100

/** A snapshot belongs to one query only. Publish it only after a complete page is available. */
internal data class SearchBatches(
    val items: List<SeriesDto> = emptyList(),
    val nextPage: Int? = 0,
    val total: Long = 0L,
) {
    fun append(response: PageableDto<SeriesDto>): SearchBatches {
        val requested = checkNotNull(nextPage)
        val merged = (items + response.content).distinctBy { it.id }
        val next = requested + 1
        val more = when {
            response.totalPages > 0 -> next < response.totalPages
            response.totalElements > 0 -> merged.size < response.totalElements
            else -> response.content.size >= (response.size.takeIf { it > 0 } ?: SEARCH_SIZE)
        }
        if (!more && response.totalElements > merged.size) {
            throw IOException("Search ended before all distinct series arrived")
        }
        if (merged.size == items.size && (more || response.content.isNotEmpty())) {
            throw IOException("Search results did not advance")
        }
        return SearchBatches(
            items = merged,
            nextPage = next.takeIf { more },
            total = if (more) maxOf(response.totalElements, merged.size.toLong()) else merged.size.toLong(),
        )
    }
}

/** Global search within a connection has no library id; a library search always supplies one. */
internal data class KomgaSearchScope(val account: String, val libraryId: String?) {
    suspend fun find(
        client: KomgaApiClient,
        text: String,
        tags: List<String>,
        authors: List<AuthorDto>,
        page: Int = 0,
    ): PageableDto<SeriesDto> {
        require(client.readerScope == account) { "Komga search connection changed" }
        return client.getSeries(
            libraryId = libraryId,
            search = text.trim().ifEmpty { null },
            tag = tags.ifEmpty { null },
            author = authors.map { if (it.role.isNullOrBlank()) it.name else "${it.name},${it.role}" }.ifEmpty { null },
            page = page,
            size = SEARCH_SIZE,
        )
    }
}

internal data class SearchSeriesSubtitle(val label: String?, val ordinal: Int? = null)

internal fun searchSeriesSubtitles(results: List<SeriesDto>, useMetadata: Boolean): Map<String, SearchSeriesSubtitle> = buildMap {
    for ((title, duplicates) in results.groupBy { KomgaTitles.series(it, useMetadata).searchLabelKey() }) {
        if (duplicates.size < 2) continue

        val byPublisher = duplicates.groupBy { it.metadata.publisher?.trim()?.takeIf(String::isNotEmpty)?.searchLabelKey() }
        val uniquePublishers = byPublisher.filter { (publisher, matches) -> publisher != null && matches.size == 1 }
        val publisherSeries = uniquePublishers.values.mapTo(mutableSetOf()) { it.single().id }
        for (matches in uniquePublishers.values) {
            val series = matches.single()
            put(series.id, SearchSeriesSubtitle(series.metadata.publisher?.trim()))
        }

        val needsFolder = duplicates.filter { it.id !in publisherSeries }
        val folders = needsFolder.associate { series ->
            series.id to KomgaTitles.originalSeriesName(series).trim()
                .takeIf { it.isNotEmpty() && it.searchLabelKey() != title }
        }
        val folderCounts = folders.values.groupingBy { it?.searchLabelKey() }.eachCount()
        // Use series IDs for stable numbering even when the server changes result order.
        duplicates.sortedBy { it.id }.forEachIndexed { index, series ->
            if (series.id in publisherSeries) return@forEachIndexed
            val folder = folders[series.id]
            val key = folder?.searchLabelKey()
            val distinct = key != null && folderCounts[key] == 1 && key !in uniquePublishers
            put(series.id, SearchSeriesSubtitle(folder, if (distinct) null else index + 1))
        }
    }
}

private fun String.searchLabelKey(): String = trim().lowercase()
