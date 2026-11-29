package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.model.BookDto
import app.mihonsy.komga.data.model.PageableDto
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class HomeSectionTest {
    @Test
    fun `resuming a book and starting the next volume use distinct server results`() = runBlocking {
        val client = mockk<KomgaApiClient>()
        val current = BookDto("current", "Current")
        val next = BookDto("next", "Next")
        coEvery {
            client.getBooks(readStatus = "IN_PROGRESS", sort = "readProgress.readDate,desc", size = 3)
        } returns PageableDto(content = listOf(current))
        coEvery { client.getBooksOnDeck(3) } returns listOf(next)

        assertEquals(listOf(current), HomeSection.ContinueReading.load(client, 3).books)
        assertEquals(listOf(next), HomeSection.OnDeck.load(client, 3).books)
    }
}
