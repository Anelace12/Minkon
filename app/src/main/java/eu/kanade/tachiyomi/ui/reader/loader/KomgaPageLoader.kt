package eu.kanade.tachiyomi.ui.reader.loader

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** A selected page drives the window. Binding an adjacent holder never shifts it. */
internal class KomgaPageLoader(
    private val chapter: ReaderChapter,
    private val source: KomgaSource,
    private val cache: ChapterCache = Injekt.get(),
) : PageLoader() {
    override var isLocal = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val jobs = mutableMapOf<Int, Job>()
    private var window = emptySet<Int>()
    private var anchor = -1
    private var direction = 1
    private val chapterKey = "${source.readerPartition}/${chapter.chapter.url}"

    override suspend fun getPages(): List<ReaderPage> {
        val dbChapter = requireNotNull(chapter.chapter.toDomainChapter())
        val pages = try {
            cache.getPageListFromCache(dbChapter.copy(url = chapterKey))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            source.getPageList(chapter.chapter).also {
                if (it.isNotEmpty()) cache.putPageListToCache(dbChapter.copy(url = chapterKey), it)
            }
        }
        return pages.mapIndexed { i, page -> ReaderPage(i, page.url, page.imageUrl) }
    }

    @Synchronized
    fun select(index: Int) {
        val pages = chapter.pages ?: return
        if (index !in pages.indices || isRecycled) return
        if (anchor >= 0 && index != anchor) direction = if (index > anchor) 1 else -1
        anchor = index
        window = listOf(index, index + direction, index + 2 * direction, index - direction)
            .filter { it in pages.indices }.toSet()
        for (stale in jobs.keys - window) {
            jobs.remove(stale)?.cancel()
            if (pages[stale].status != Page.State.Ready) pages[stale].status = Page.State.Queue
        }
        window.forEach { enqueue(pages[it]) }
    }

    @Synchronized
    override fun retryPage(page: ReaderPage) {
        page.status = Page.State.Queue
        enqueue(page)
    }

    override suspend fun loadPage(page: ReaderPage) {
        synchronized(this) {
            // A webtoon can show several pages together. A bound holder can request its own
            // missing page, but cannot enqueue neighbours or displace the current window.
            enqueue(page)
        }
    }

    private fun enqueue(page: ReaderPage) {
        val key = "$chapterKey/${page.index}"
        if (jobs.containsKey(page.index) || isRecycled) return
        if (page.status == Page.State.Ready && cache.isImageInCache(key)) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                slots.withPermit {
                    if (!cache.isImageInCache(key)) {
                        page.status = Page.State.DownloadImage
                        source.getImage(page).use { response ->
                            suspendCancellableCoroutine<Unit> { transfer ->
                                transfer.invokeOnCancellation { response.close() }
                                try {
                                    cache.putImageToCache(key, response)
                                    check(cache.isImageInCache(key)) { "Page cache write failed" }
                                    transfer.resume(Unit)
                                } catch (e: Exception) {
                                    transfer.resumeWithException(e)
                                }
                            }
                        }
                    }
                    ensureActive()
                    synchronized(this@KomgaPageLoader) {
                        ensureActive()
                        page.stream = { cache.getImageFile(key).inputStream() }
                        page.status = Page.State.Ready
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(this@KomgaPageLoader) {
                    ensureActive()
                    page.status = Page.State.Error(e)
                }
            }
        }
        jobs[page.index] = job
        job.invokeOnCompletion {
            synchronized(this) { jobs.remove(page.index, job) }
        }
        job.start()
    }

    override fun recycle() {
        super.recycle()
        scope.cancel()
    }
}
