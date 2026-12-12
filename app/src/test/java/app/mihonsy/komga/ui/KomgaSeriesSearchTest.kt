package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
import app.mihonsy.komga.data.model.SeriesMetadataDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class KomgaSeriesSearchTest {
    private val client = mockk<KomgaApiClient>().also { every { it.readerScope } returns "account-A" }

    @Test
    fun libraryAndGlobalSearchUseDifferentQueriesForTheSameText() = runBlocking {
        val inside = SeriesDto("s1", "Hit Alpha")
        val outside = SeriesDto("s2", "Hit Beta")
        coEvery { client.getSeries(libraryId = "alpha", search = "Hit", size = 100) } returns PageableDto(listOf(inside))
        coEvery { client.getSeries(search = "Hit", size = 100) } returns PageableDto(listOf(inside, outside))
        assertEquals(listOf(inside), KomgaSearchScope("account-A", "alpha").find(client, "Hit", emptyList(), emptyList()).content)
        assertEquals(listOf(inside, outside), KomgaSearchScope("account-A", null).find(client, "Hit", emptyList(), emptyList()).content)
    }

    @Test
    fun filtersWithoutTextStillIncludeTheSelectedLibrary() = runBlocking {
        coEvery {
            client.getSeries(libraryId = "beta", tag = listOf("tag"), author = listOf("Writer,writer"), size = 100)
        } returns PageableDto(emptyList())
        KomgaSearchScope("account-A", "beta").find(client, "  ", listOf("tag"), listOf(AuthorDto("Writer", "writer")))
        coVerify(exactly = 1) {
            client.getSeries(libraryId = "beta", tag = listOf("tag"), author = listOf("Writer,writer"), size = 100)
        }
    }

    @Test
    fun identicalLibraryIdsOnDifferentConnectionsCannotShareASearchSession() {
        val a = KomgaSearchScope("account-A", "same-id")
        val b = KomgaSearchScope("account-B", "same-id")
        assertNotEquals(a, b)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { b.find(client, "Hit", emptyList(), emptyList()) }
        }
    }

    @Test
    fun duplicateTitlesUseUniquePublishersAndDecodedFolders() {
        val results = listOf(
            edition("a", publisher = "Distinct Press", folder = "Edition A"),
            edition("b", publisher = "Shared Press", folder = "Edition%20B"),
            edition("c", publisher = " shared press ", folder = "Edition C"),
            edition("d", publisher = "Distinct Press", folder = "Edition D", title = "Another title"),
        )

        assertEquals(
            mapOf(
                "a" to SearchSeriesSubtitle("Distinct Press"),
                "b" to SearchSeriesSubtitle("Edition B"),
                "c" to SearchSeriesSubtitle("Edition C"),
            ),
            searchSeriesSubtitles(results, useMetadata = true),
        )
    }

    @Test
    fun indistinguishableFoldersAndPublisherLabelCollisionsUseStableOrdinals() {
        val results = listOf(
            edition("d", folder = "Same Folder"),
            edition("b", folder = "Distinct Press"),
            edition("c", folder = "same folder"),
            edition("a", publisher = "Distinct Press", folder = "Edition A"),
        )
        val expected = mapOf(
            "a" to SearchSeriesSubtitle("Distinct Press"),
            "b" to SearchSeriesSubtitle("Distinct Press", 2),
            "c" to SearchSeriesSubtitle("same folder", 3),
            "d" to SearchSeriesSubtitle("Same Folder", 4),
        )

        assertEquals(expected, searchSeriesSubtitles(results, useMetadata = true))
        assertEquals(expected, searchSeriesSubtitles(results.reversed(), useMetadata = true))
    }

    @Test
    fun rawModeGroupsOriginalFolderTitlesAndDoesNotRepeatTheFolder() {
        val results = listOf(
            edition("a", folder = "Shared Folder", title = "First Title"),
            edition("b", folder = "Shared Folder", title = "Second Title"),
            edition("c", folder = "Other Folder", title = "First Title"),
        )

        assertEquals(
            mapOf("a" to SearchSeriesSubtitle(null, 1), "b" to SearchSeriesSubtitle(null, 2)),
            searchSeriesSubtitles(results, useMetadata = false),
        )
    }

    private fun edition(id: String, folder: String, publisher: String? = null, title: String = "Shared Title") = SeriesDto(
        id = id,
        name = "Server name $id",
        url = "/library%2F$folder",
        metadata = SeriesMetadataDto(title = title, publisher = publisher),
    )
}
