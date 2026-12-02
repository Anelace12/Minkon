package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.content.SharedPreferences
import eu.kanade.tachiyomi.data.download.model.Download
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadManagerHandleTest {
    private val persistedQueue = mockk<SharedPreferences>()
    private val context = mockk<Context> {
        every { getSharedPreferences("active_downloads", Context.MODE_PRIVATE) } returns persistedQueue
    }

    @Test
    fun coldReaderOpeningUnqueuedChapterDoesNotResolveManager() = runTest {
        every { persistedQueue.contains("42") } returns false
        val handle = DownloadManagerHandle { error("An unrelated queue must stay unresolved") }

        handle.prepareReaderQueue(context, 42L)
        assertNull(handle.cancelForReader(42L))
        assertFalse(handle.isInitialized())
    }

    @Test
    fun persistedMatchingChapterWaitsForRestoredQueue() = runTest {
        every { persistedQueue.contains("42") } returns true
        val restoration = CompletableDeferred<Unit>()
        val queued = mockk<Download>()
        val manager = mockk<DownloadManager> {
            every { getQueuedDownloadOrNull(42L) } answers { queued.takeIf { restoration.isCompleted } }
            coEvery { awaitQueueRestore() } coAnswers { restoration.await() }
        }
        val handle = DownloadManagerHandle { manager }

        val result = async(start = CoroutineStart.UNDISPATCHED) { handle.prepareReaderQueue(context, 42L) }
        assertTrue(handle.isInitialized())
        assertFalse(result.isCompleted)
        restoration.complete(Unit)

        result.await()
        every { manager.cancelQueuedDownloads(listOf(queued)) } just runs
        assertSame(queued, handle.cancelForReader(42L))
        coVerify(exactly = 1) { manager.awaitQueueRestore() }
        verify(exactly = 2) { manager.getQueuedDownloadOrNull(42L) }
    }

    @Test
    fun alreadyInitializedManagerUsesInMemoryQueueEvenWithNoPersistedEntry() = runTest {
        val queued = mockk<Download>()
        val manager = mockk<DownloadManager> {
            every { getQueuedDownloadOrNull(42L) } returns queued
        }
        val handle = DownloadManagerHandle { manager }
        assertSame(manager, handle.value)

        handle.prepareReaderQueue(context, 42L)
        every { manager.cancelQueuedDownloads(listOf(queued)) } just runs
        assertSame(queued, handle.cancelForReader(42L))
        verify(exactly = 0) { persistedQueue.contains(any()) }
        coVerify(exactly = 0) { manager.awaitQueueRestore() }
    }

    @Test
    fun changesBetweenPreparationAndCancellationUseTheCurrentQueue() = runTest {
        val old = mockk<Download>()
        val replacement = mockk<Download>()
        var live: Download? = old
        val manager = mockk<DownloadManager> {
            every { getQueuedDownloadOrNull(42L) } answers { live }
            every { cancelQueuedDownloads(listOf(replacement)) } just runs
        }
        val handle = DownloadManagerHandle { manager }
        assertSame(manager, handle.value)

        handle.prepareReaderQueue(context, 42L)
        live = null
        assertNull(handle.cancelForReader(42L))
        verify(exactly = 0) { manager.cancelQueuedDownloads(any()) }

        live = old
        handle.prepareReaderQueue(context, 42L)
        live = replacement
        assertSame(replacement, handle.cancelForReader(42L))
        verify(exactly = 1) { manager.cancelQueuedDownloads(listOf(replacement)) }
        verify(exactly = 0) { manager.cancelQueuedDownloads(listOf(old)) }
    }
}
