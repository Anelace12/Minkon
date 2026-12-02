package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.content.SharedPreferences
import eu.kanade.tachiyomi.data.download.model.Download
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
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

        assertNull(handle.queuedForReader(context, 42L))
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

        val result = async(start = CoroutineStart.UNDISPATCHED) { handle.queuedForReader(context, 42L) }
        assertTrue(handle.isInitialized())
        assertFalse(result.isCompleted)
        restoration.complete(Unit)

        assertSame(queued, result.await())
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

        assertSame(queued, handle.queuedForReader(context, 42L))
        verify(exactly = 0) { persistedQueue.contains(any()) }
        coVerify(exactly = 0) { manager.awaitQueueRestore() }
    }
}
