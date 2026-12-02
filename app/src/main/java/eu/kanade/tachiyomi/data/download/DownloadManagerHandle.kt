package eu.kanade.tachiyomi.data.download

import android.content.Context
import eu.kanade.tachiyomi.data.download.model.Download

/** Shares the existing process-wide manager while letting readers skip empty queues. */
class DownloadManagerHandle(factory: () -> DownloadManager) : Lazy<DownloadManager> {
    private val manager = lazy(this, factory)
    override val value get() = manager.value
    override fun isInitialized() = manager.isInitialized()

    suspend fun queuedForReader(context: Context, chapterId: Long): Download? {
        // Serialize the cold check with manager construction: restore temporarily clears its store.
        val existing = synchronized(this) {
            if (!isInitialized() && !DownloadStore.contains(context, chapterId)) return null
            value
        }
        existing.getQueuedDownloadOrNull(chapterId)?.let { return it }
        existing.awaitQueueRestore()
        return existing.getQueuedDownloadOrNull(chapterId)
    }
}
