package eu.kanade.tachiyomi.ui.reader.loader

import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

/** A selected page drives the window. Binding an adjacent holder never shifts it. */
internal class KomgaPageLoader(
    private val chapter: ReaderChapter,
    private val source: KomgaSource,
    private val cache: ChapterCache = Injekt.get(),
    private val networkGeneration: () -> Long = { 0 },
) : PageLoader() {
    override var isLocal = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val openingTransferFinished = CompletableDeferred<Unit>()
    private val jobs = mutableMapOf<Int, RunningRequest>()
    private val pending = mutableMapOf<Int, Request>()
    private val holdersBeforeSelection = mutableSetOf<ReaderPage>()
    private var visible = emptySet<Int>()
    private var anchor = -1
    private var openingIndex = -1
    private var direction = 1
    private val chapterKey = "${source.readerPartition}/${chapter.chapter.url}"

    override suspend fun getPages(): List<ReaderPage> {
        val dbChapter = requireNotNull(chapter.chapter.toDomainChapter())
        val pages = try {
            cache.getPageListFromCache(dbChapter.copy(url = chapterKey))
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val generation = networkGeneration()
            val remotePages = try {
                source.getPageList(chapter.chapter)
            } catch (error: IOException) {
                throw error.asKomgaTransportFailure(generation)
            }
            currentCoroutineContext().ensureActive()
            remotePages.also {
                if (it.isNotEmpty()) cache.putPageListToCache(dbChapter.copy(url = chapterKey), it)
            }
        }
        return pages.mapIndexed { i, page -> ReaderPage(i, page.url, page.imageUrl) }
    }

    @Synchronized
    fun select(index: Int, visibleExtra: Int? = null) {
        val pages = chapter.pages ?: return
        if (index !in pages.indices || isRecycled) return
        if (anchor == -1) openingIndex = index
        if (anchor >= 0 && index != anchor) direction = if (index > anchor) 1 else -1
        anchor = index
        visible = setOfNotNull(index, visibleExtra?.takeIf { it in pages.indices })
        val window = (visible + listOf(index + direction, index + 2 * direction, index - direction))
            .filter { it in pages.indices }.toSet()

        cancelAutomaticRetriesExcept(visible)
        pending.keys.retainAll(window)
        for ((pageIndex, running) in jobs.toMap()) {
            if (pageIndex !in window) cancel(running)
        }
        window.forEach { enqueueIfNeeded(pages[it]) }
        holdersBeforeSelection.forEach(::enqueueIfNeeded)
        holdersBeforeSelection.clear()
    }

    @Synchronized
    override fun retryPage(page: ReaderPage) {
        if (isRecycled) return
        val running = jobs[page.index]
        if (running?.job?.isActive == true && page.status !is Page.State.Error) return
        page.status = Page.State.Queue
        enqueue(Request(page))
    }

    @Synchronized
    fun retryPageAutomatically(page: ReaderPage): Boolean {
        if (isRecycled || page.index !in visible) return false
        val fallback = page.status as? Page.State.Error ?: return false
        page.status = Page.State.Queue
        enqueue(Request(page, fallback))
        return true
    }

    @Synchronized
    fun cancelAutomaticRetries(retainVisibility: Boolean = false) {
        if (!retainVisibility) visible = emptySet()
        cancelAutomaticRetriesExcept(emptySet())
    }

    override suspend fun loadPage(page: ReaderPage) {
        synchronized(this) {
            // A bound holder can request its own missing page without shifting the window.
            if (isRecycled) return
            if (anchor >= 0) enqueueIfNeeded(page) else holdersBeforeSelection.add(page)
        }
    }

    private fun cancelAutomaticRetriesExcept(retained: Set<Int>) {
        for (index in pending.keys - retained) {
            val fallback = pending[index]?.previousError ?: continue
            pending.remove(index)?.page?.status = fallback
        }
        for ((index, running) in jobs.toMap()) {
            if (index !in retained && running.request.previousError != null) cancel(running)
        }
    }

    private fun cancel(running: RunningRequest) {
        if (!running.job.isActive) return
        val request = running.request
        if (request.page.status != Page.State.Ready && request.page.status !is Page.State.Error) {
            request.page.status = request.previousError ?: Page.State.Queue
        }
        running.job.cancel()
    }

    private fun enqueueIfNeeded(page: ReaderPage) {
        val key = "$chapterKey/${page.index}"
        if (isRecycled || page.status is Page.State.Error) return
        if (page.status == Page.State.Ready && cache.isImageInCache(key)) return
        if (jobs[page.index]?.job?.isActive == true) return
        pending.putIfAbsent(page.index, Request(page))
        if (page.index !in jobs) enqueue(checkNotNull(pending.remove(page.index)))
    }

    private fun enqueue(request: Request) {
        val page = request.page
        val index = page.index
        if (index in jobs) {
            pending[index] = request
            return
        }
        val key = "$chapterKey/$index"
        val opening = index == openingIndex
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (!opening) openingTransferFinished.await()
                transferPage(page, key, opening)
                synchronized(this@KomgaPageLoader) {
                    ensureActive()
                    page.stream = { cache.getImageFile(key).inputStream() }
                    page.status = Page.State.Ready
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
        jobs[index] = RunningRequest(request, job)
        job.invokeOnCompletion {
            synchronized(this) {
                jobs.remove(index)
                if (opening) openingTransferFinished.complete(Unit)
                val next = pending.remove(index)
                if (!isRecycled && next != null) enqueue(next)
            }
        }
        job.start()
    }

    private suspend fun transferPage(page: ReaderPage, key: String, opening: Boolean) {
        cache.withImageWrite(key) {
            slots.withPermit {
                if (cache.isImageInCache(key)) {
                    if (opening) openingTransferFinished.complete(Unit)
                    return@withPermit
                }
                val context = currentCoroutineContext()
                val generation = networkGeneration()
                synchronized(this) {
                    context.ensureActive()
                    page.progress = 0
                    page.status = Page.State.DownloadImage
                }
                val networkFailure = { e: IOException -> e.asKomgaTransportFailure(generation) }
                source.transferReaderImage(page, networkFailure) { response, checkActive ->
                    cache.putReaderImageToCache(key, response.body, networkFailure, checkActive)
                }
            }
        }
    }

    @Synchronized
    override fun recycle() {
        super.recycle()
        holdersBeforeSelection.clear()
        pending.clear()
        scope.cancel()
    }

    private data class Request(val page: ReaderPage, val previousError: Page.State.Error? = null)
    private data class RunningRequest(val request: Request, val job: Job)
}
