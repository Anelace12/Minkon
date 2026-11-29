package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.AuthorDto
import app.mihonsy.komga.data.model.PageableDto
import app.mihonsy.komga.data.model.SeriesDto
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
        assertEquals(listOf(inside), KomgaSearchScope("account-A", "alpha").find(client, "Hit", emptyList(), emptyList()))
        assertEquals(listOf(inside, outside), KomgaSearchScope("account-A", null).find(client, "Hit", emptyList(), emptyList()))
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
}
