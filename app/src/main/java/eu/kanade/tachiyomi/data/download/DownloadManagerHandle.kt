package eu.kanade.tachiyomi.data.download

import android.content.Context
import eu.kanade.tachiyomi.data.download.model.Download

/** Shares the existing process-wide manager while letting readers skip empty queues. */
class DownloadManagerHandle(factory: () -> DownloadManager) : Lazy<DownloadManager> {
    private val manager = lazy(this, factory)
    override val value get() = manager.value
    override fun isInitialized() = manager.isInitialized()

    suspend fun prepareReaderQueue(context: Context, chapterId: Long) {
        // Serialize the cold check with manager construction: restore temporarily clears its store.
        val existing = synchronized(this) {
            if (!isInitialized() && !DownloadStore.contains(context, chapterId)) return
            value
        }
        if (existing.getQueuedDownloadOrNull(chapterId) == null) existing.awaitQueueRestore()
    }

    fun cancelForReader(chapterId: Long): Download? {
        if (!isInitialized()) return null
        val existing = value
        return existing.getQueuedDownloadOrNull(chapterId)?.also { existing.cancelQueuedDownloads(listOf(it)) }
    }
}
