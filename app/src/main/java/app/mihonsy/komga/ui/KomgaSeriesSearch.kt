package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.SeriesDto

/** Global search within a connection has no library id; a library search always supplies one. */
internal data class KomgaSearchScope(val account: String, val libraryId: String?) {
    suspend fun find(client: KomgaApiClient, text: String, tags: List<String>, authors: List<AuthorDto>): List<SeriesDto> {
        require(client.readerScope == account) { "Komga search connection changed" }
        return client.getSeries(
            libraryId = libraryId,
            search = text.trim().ifEmpty { null },
            tag = tags.ifEmpty { null },
            author = authors.map { if (it.role.isNullOrBlank()) it.name else "${it.name},${it.role}" }.ifEmpty { null },
            size = 100,
        ).content
    }
}
