package app.mihonsy.komga.ui

import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaListChangedException
import app.mihonsy.komga.data.model.CollectionDto
import app.mihonsy.komga.data.model.ReadingListDto
import eu.kanade.tachiyomi.R
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException

class ListIndexTest {
    @Test
    fun quickResumeKeepsVerifiedRowsAndRetriesAnIncompleteIndex() = runTest {
        val client = mockk<KomgaApiClient>()
        val state = ListIndexState(ListKind.Collections)
        coEvery { client.getCollections() } returns listOf(CollectionDto("a", "Shelf"))
        coEvery { client.getEditableCollection("a") } throws IOException()
        state.load(client)
        assertNull(state.entries?.single()?.members)
        state.resume(invalidated = false)
        coEvery { client.getCollections() } returns listOf(CollectionDto("a", "Shelf", seriesIds = listOf("3")))
        state.load(client)
        state.resume(invalidated = false)
        state.load(client)
        assertEquals(listOf("3"), state.entries?.single()?.members)
        coVerify(exactly = 2) { client.getCollections() }
        state.resume(invalidated = true)
        assertNull(state.entries)
    }

    @Test
    fun collectionOpensWithoutTouchingReadingListsOrFetchingKnownCounts() = runTest {
        val client = mockk<KomgaApiClient>()
        coEvery { client.getCollections() } returns listOf(
            CollectionDto("a", "Known", seriesIds = listOf("3", "1")),
            CollectionDto("b", "Unknown"),
            CollectionDto("c", "Limited", filtered = true),
        )
        coEvery { client.getEditableCollection("b") } throws IOException()
        val result = client.loadListIndex(ListKind.Collections)
        assertEquals(listOf("3", "1"), result.first().members)
        assertNull(result[1].members)
        assertTrue(result.last().filtered)
        assertFalse(result[1].canDelete)
        assertFalse(result.last().canDelete)
        coVerify(exactly = 1) { client.getEditableCollection(any()) }
        coVerify(exactly = 0) { client.getReadlists() }
    }

    @Test
    fun readingListUsesOnlyItsOwnDetailsAndPropagatesCancellation() = runTest {
        val client = mockk<KomgaApiClient>()
        coEvery { client.getReadlists() } returns listOf(ReadingListDto("a", "List"))
        coEvery { client.getEditableReadlist("a") } returns ReadingListDto("other", "List", listOf("z"))
        assertNull(client.loadListIndex(ListKind.ReadingLists).single().members)
        coEvery { client.getEditableReadlist("a") } returns ReadingListDto("a", "List", listOf("2", "1"))
        assertEquals(listOf("2", "1"), client.loadListIndex(ListKind.ReadingLists).single().members)
        coEvery { client.getEditableReadlist("a") } throws CancellationException()
        assertTrue(runCatching { client.loadListIndex(ListKind.ReadingLists) }.exceptionOrNull() is CancellationException)
        coVerify(exactly = 0) { client.getCollections() }
    }

    @Test
    fun onlyVerifiedEmptyListsCanBeDeletedWhenCountsAreAbsent() = runTest {
        val client = mockk<KomgaApiClient>()
        coEvery { client.getReadlists() } returns listOf(
            ReadingListDto("a", "Filtered", listOf("1"), filtered = true),
            ReadingListDto("b", "Incomplete"),
            ReadingListDto("c", "Old name"),
            ReadingListDto("d", "Repeated", listOf("1", "1")),
            ReadingListDto("e", "Empty"),
        )
        coEvery { client.getEditableReadlist("b") } throws KomgaListChangedException()
        coEvery { client.getEditableReadlist("c") } returns ReadingListDto("c", "New name", listOf("1"))
        coEvery { client.getEditableReadlist("e") } returns ReadingListDto("e", "Empty")
        coEvery { client.deleteReadlist("e", expectedMembers = emptyList(), expectedName = "Empty") } returns Unit
        val state = ListIndexState(ListKind.ReadingLists)
        state.load(client)
        val entries = requireNotNull(state.entries)
        assertEquals(listOf("e"), entries.filter { it.canDelete }.map { it.id })
        entries.forEach { state.delete(client, it) }
        assertNull(state.entries)
        assertNull(state.failure)
        coVerify(exactly = 3) { client.getEditableReadlist(any()) }
        coVerify(exactly = 1) { client.deleteReadlist(any(), expectedMembers = any(), expectedName = any()) }
    }

    @Test
    fun deleteUsesTheConfirmedSnapshotAndReloadNeverReplaysIt() = runTest {
        val item = CollectionDto("a", "Shelf", seriesIds = listOf("9", "3"))
        for ((failure, message) in listOf(
            KomgaListChangedException() to R.string.list_update_blocked,
            IOException("private details") to R.string.list_delete_unconfirmed,
        )) {
            val client = mockk<KomgaApiClient>()
            coEvery { client.getCollections() } returns listOf(item)
            coEvery {
                client.deleteCollection("a", expectedMembers = listOf("9", "3"), expectedName = "Shelf")
            } throws failure
            val state = ListIndexState(ListKind.Collections)
            state.load(client)
            val target = requireNotNull(state.entries).single()
            state.delete(client, target)
            state.resume(invalidated = true)
            state.load(client)
            assertEquals(message, state.failure)
            assertEquals("Shelf", state.failedTarget)
            assertNull(state.entries)
            coVerify(exactly = 1) { client.getCollections() }
            state.refresh()
            state.load(client)
            state.delete(client, target)
            assertEquals(target, state.entries?.single())
            assertNull(state.failure)
            coVerify(exactly = 1) { client.deleteCollection(any(), expectedMembers = any(), expectedName = any()) }
        }
    }

    @Test
    fun aSecondConfirmationAndResumeCannotRaceAnOutstandingDeletion() = runTest {
        val client = mockk<KomgaApiClient>()
        val state = ListIndexState(ListKind.ReadingLists)
        val release = CompletableDeferred<Unit>()
        coEvery { client.getReadlists() } returns listOf(ReadingListDto("r", "List", listOf("b")))
        coEvery { client.deleteReadlist("r", expectedMembers = listOf("b"), expectedName = "List") } coAnswers {
            release.await()
        }
        state.load(client)
        val target = requireNotNull(state.entries).single()
        val first = async(start = CoroutineStart.UNDISPATCHED) { state.delete(client, target) }
        assertTrue(state.deleting)
        state.refresh()
        val duplicate = async(start = CoroutineStart.UNDISPATCHED) { state.delete(client, target) }
        assertTrue(duplicate.isCompleted)
        assertEquals(0, state.revision)
        release.complete(Unit)
        first.await()
        assertFalse(state.deleting)
        assertEquals(1, state.revision)
        coVerify(exactly = 1) { client.deleteReadlist(any(), expectedMembers = any(), expectedName = any()) }
    }

    @Test
    fun delayedResponseCannotRestoreMembersRemovedOnTheDetailScreen() = runTest {
        val client = mockk<KomgaApiClient>()
        val state = ListIndexState(ListKind.Collections)
        val release = CompletableDeferred<Unit>()
        val original = CollectionDto("c", "Shelf", seriesIds = listOf("a", "b"))
        coEvery { client.getCollections() } coAnswers {
            release.await()
            listOf(original)
        }
        val old = async(start = CoroutineStart.UNDISPATCHED) { state.load(client) }
        assertFalse(old.isCompleted)
        state.refresh()
        coEvery { client.getCollections() } returns listOf(original.copy(seriesIds = listOf("b")))
        state.load(client)
        release.complete(Unit)
        old.await()
        assertEquals(listOf("b"), state.entries?.single()?.members)
    }
}
