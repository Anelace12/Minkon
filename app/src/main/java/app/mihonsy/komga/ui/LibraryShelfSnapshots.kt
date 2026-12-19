package app.mihonsy.komga.ui

import java.net.URLEncoder
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.LibraryDto
import app.mihonsy.komga.data.model.SeriesDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

internal data class LibraryShelfFailure(val message: Int, val refreshDirectory: Boolean)

internal data class LibraryShelfQuery(
    val scope: String,
    val libraryId: String?,
    val filterType: String?,
    val filterValue: String?,
    val sortPreference: String,
    val apiSort: String?,
    val readFilter: ReadFilter,
) {
    fun failure(directoryError: Int?, seriesError: Int?): LibraryShelfFailure? {
        // Refreshing the directory advances the shared revision and retries both requests.
        if (directoryError != null && filterType.isNullOrBlank()) {
            return LibraryShelfFailure(directoryError, refreshDirectory = true)
        }
        return seriesError?.let { LibraryShelfFailure(it, refreshDirectory = false) }
    }

    fun key(id: String? = libraryId): String = listOf(
        scope, id.orEmpty(), filterType.orEmpty(), filterValue.orEmpty(), sortPreference, readFilter.name,
    ).joinToString("/") { value ->
        // Match Android Uri.encode so already-saved shelf anchors continue to resolve.
        URLEncoder.encode(value, "UTF-8").replace("+", "%20").replace("%21", "!").replace("%27", "'")
            .replace("%28", "(").replace("%29", ")").replace("%7E", "~")
    }

    suspend fun restore(cache: TabDataCache<String, List<SeriesDto>>, disk: TabSnapshotDisk, revision: Int? = null): List<SeriesDto>? {
        val key = key()
        cache.peek(key)?.let { return it }
        val saved = disk.readSnapshot(scope, "series-v1/$key", seriesSerializer) ?: return null
        cache.seed(key, saved.value, revision, saved.checkedAt)
        return cache.peek(key)
    }

    suspend fun load(
        cache: TabDataCache<String, List<SeriesDto>>,
        disk: TabSnapshotDisk,
        client: KomgaApiClient,
        revision: Int,
        progress: TabLoadProgress<List<SeriesDto>> = cache.progress(key(), revision),
        onFirstPage: suspend (List<SeriesDto>) -> Unit = {},
    ): List<SeriesDto> {
        val key = key()
        return progress.watching {
            cache.load(key, revision) {
                withContext(Dispatchers.IO) {
                    val all = mutableListOf<SeriesDto>()
                    var page = 0
                    var more: Boolean
                    do {
                        progress.awaitViewer()
                        val response = client.getSeries(
                            libraryId = libraryId,
                            readStatus = readFilter.komgaValue,
                            tag = filterValue?.takeIf { filterType == "tag" }?.let(::listOf),
                            genre = filterValue?.takeIf { filterType == "genre" }?.let(::listOf),
                            author = filterValue?.takeIf { filterType == "author" }?.let(::listOf),
                            sort = apiSort,
                            page = page,
                            size = 200,
                        )
                        page++
                        response.content.mapTo(all) { it.forShelfSnapshot() }
                        more = page < response.totalPages || all.size < response.totalElements
                        if (more && response.content.isEmpty()) throw java.io.IOException("Incomplete library")
                        if (page == 1 && more && cache.peek(key) == null) {
                            val first = all.toList()
                            progress.preview.value = first
                            onFirstPage(first)
                        }
                    } while (more)
                    // A previous write may have failed or exceeded the disk limit. Only an
                    // atomic replacement can renew the on-disk timestamp, even on a memory hit.
                    val previous = cache.peek(key)
                    disk.write(scope, "series-v1/$key", seriesSerializer, all)
                    if (previous == all) previous else all
                }
            }
        }
    }
}

private val seriesSerializer = ListSerializer(SeriesDto.serializer())
private val directorySerializer = ListSerializer(LibraryDto.serializer())
private const val DIRECTORY_KEY = "library-directory-v1"

internal suspend fun restoreLibraryDirectory(
    cache: TabDataCache<String, List<LibraryDto>>,
    disk: TabSnapshotDisk,
    scope: String,
    revision: Int? = null,
): List<LibraryDto>? {
    cache.peek(scope)?.let { return it }
    val saved = disk.readSnapshot(scope, DIRECTORY_KEY, directorySerializer) ?: return null
    cache.seed(scope, saved.value, revision, saved.checkedAt)
    return cache.peek(scope)
}

internal suspend fun loadLibraryDirectory(
    cache: TabDataCache<String, List<LibraryDto>>,
    disk: TabSnapshotDisk,
    client: KomgaApiClient,
    revision: Int,
): List<LibraryDto> {
    val scope = client.readerScope
    return cache.load(scope, revision) {
        val result = client.getLibraries().map { LibraryDto(id = it.id, name = it.name) }
        disk.write(scope, DIRECTORY_KEY, directorySerializer, result)
        result
    }
}

internal fun List<LibraryDto>.selectedLibrary(current: String?, saved: String?): String? =
    current?.takeIf { id -> any { it.id == id } }
        ?: saved?.takeIf { id -> any { it.id == id } }
        ?: firstOrNull()?.id

/** Restore the directory and its selected shelf together. No server client is needed. */
internal suspend fun restoreLibraryShelf(
    directoryCache: TabDataCache<String, List<LibraryDto>>,
    shelfCache: TabDataCache<String, List<SeriesDto>>,
    disk: TabSnapshotDisk,
    scope: String,
    saved: String?,
    sortPreference: String,
    apiSort: String?,
    readFilter: ReadFilter,
    revision: Int?,
): List<LibraryDto>? {
    val directory = restoreLibraryDirectory(directoryCache, disk, scope, revision) ?: return null
    val id = directory.selectedLibrary(null, saved) ?: return directory
    LibraryShelfQuery(scope, id, null, null, sortPreference, apiSort, readFilter)
        .restore(shelfCache, disk, revision)
    return directory
}
