package eu.kanade.tachiyomi.ui.reader.loader

import app.mihonsy.komga.source.KomgaSource
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.KomgaNameCache
import kotlinx.serialization.json.JsonPrimitive
import eu.kanade.tachiyomi.data.cache.CachedPageList
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.network.HttpException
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID

/** A selected page drives the window. Binding an adjacent holder never shifts it. */
internal class KomgaPageLoader(
    private val chapter: ReaderChapter,
    private val source: KomgaSource,
    private val cache: ChapterCache = Injekt.get(),
    private val networkGeneration: () -> Long = { 0 },
) : PageLoader() {
    override var isLocal = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var openingFinished = false
    private val jobs = mutableMapOf<Int, RunningRequest>()
    private val pending = mutableMapOf<Int, Request>()
    private val holdersBeforeSelection = mutableSetOf<ReaderPage>()
    private var visible = emptySet<Int>()
    private var anchor = -1
    private var openingIndex = -1
    private var direction = 1
    private var prefetchPaused = false
    private val chapterKey = "${source.readerPartition}/${chapter.chapter.url}"
    private var imageKey = chapterKey
    private var legacyImageKey: String? = null
    private var attemptedCount = 0
    internal var fetchedPageCount = 0
        private set

    override suspend fun getPages(): List<ReaderPage> {
        val dbChapter = requireNotNull(chapter.chapter.toDomainChapter())
        fun cached(key: String) = try {
            cache.getPageSnapshot(dbChapter.copy(url = key)).takeIf { snapshot ->
                // Previous builds trusted the response order. Do not associate an old
                // image at this index with a different book or a repaired page number.
                val client = source.apiClient()
                val bookId = dbChapter.url.substringAfterLast('/')
                snapshot.pages.isNotEmpty() && snapshot.pages.indices.all { index ->
                    val page = snapshot.pages[index]
                    val url = client.pageImageUrl(bookId, index + 1)
                    page.index == index && page.url == url && page.imageUrl == url
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        val cachedList = cached(chapterKey) ?: run {
            val oldUrl = (dbChapter.memo[KomgaDbBridge.LEGACY_CHAPTER] as? JsonPrimitive)?.content
                ?: return@run null
            val oldKey = legacyChapterCacheKey(
                dbChapter.url, oldUrl, source.readerPartition, source.forUrlOrNull(oldUrl)?.readerPartition,
            ) ?: return@run null
            cached(oldKey)?.also { legacyImageKey = it.imageKey(oldKey) }
        }
        val count = KomgaNameCache.pageCount(dbChapter.memo)
        val selected = if (cachedList == null) {
            attemptedCount = count
            fetchPages()
        } else {
            refreshPages(cachedList.pages.size, count)?.also { legacyImageKey = null } ?: cachedList
        }
        imageKey = selected.imageKey(chapterKey)
        return selected.pages.toReaderPages()
    }

    private fun List<Page>.toReaderPages() = mapIndexed { i, page -> ReaderPage(i, page.url, page.imageUrl) }

    private fun CachedPageList.imageKey(base: String) = imageGeneration?.let { "$base/pages/$it" } ?: base

    private suspend fun fetchPages(expected: Int? = null): CachedPageList {
        val generation = networkGeneration()
        val pages = try {
            source.getPageList(chapter.chapter)
        } catch (error: Exception) {
            throw error.asKomgaReadFailure(generation)
        }
        currentCoroutineContext().ensureActive()
        // A replaced volume can keep the same page URLs while all their contents change.
        // Old prefetch jobs keep their own keys and can never fill the new page list.
        val snapshot = CachedPageList(pages, imageGeneration = UUID.randomUUID().toString())
        if (pages.isNotEmpty() && (expected == null || pages.size == expected)) {
            val dbChapter = requireNotNull(chapter.chapter.toDomainChapter())
            cache.putPageSnapshot(dbChapter.copy(url = chapterKey), snapshot)
            fetchedPageCount = pages.size
        }
        return snapshot
    }

    /** A page list can predate a replacement under the same book ID. Only replace a usable
     * cached copy with a matching list. An unavailable server must not block offline opening. */
    private suspend fun refreshPages(actual: Int, expected: Int): CachedPageList? {
        if (expected <= 0 || actual == expected || attemptedCount == expected) return null
        attemptedCount = expected
        return try {
            withTimeoutOrNull(1_000L) { fetchPages(expected).takeIf { it.pages.size == expected } }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** A verified book response may arrive after getPages, or after neighbor preload.
     * Swap the entire loader before selection so old in-flight work cannot claim a new page. */
    internal suspend fun reconcilePageCount(expected: Int, preloaded: Boolean) {
        val previous = chapter.pages ?: return
        if (preloaded) attemptedCount = 0
        val fresh = refreshPages(previous.size, expected) ?: return
        val replacement = fresh.pages.toReaderPages().onEach { it.chapter = chapter }
        withContext(Dispatchers.Main.immediate) {
            if (isRecycled || chapter.pageLoader !== this@KomgaPageLoader || chapter.pages !== previous) {
                return@withContext
            }
            chapter.pageLoader = KomgaPageLoader(chapter, source, cache, networkGeneration).also {
                it.fetchedPageCount = expected
                it.imageKey = fresh.imageKey(chapterKey)
            }
            chapter.requestedPage = chapter.requestedPage.coerceIn(replacement.indices)
            chapter.state = ReaderChapter.State.Loaded(replacement)
            recycle()
        }
    }

    @Synchronized
    fun select(index: Int, visibleExtra: Int? = null) {
        val pages = chapter.pages ?: return
        if (index !in pages.indices || isRecycled) return
        if (anchor == -1) openingIndex = index
        if (anchor >= 0 && index != anchor) direction = if (index > anchor) 1 else -1
        anchor = index
        visible = setOfNotNull(index, visibleExtra?.takeIf { it in pages.indices })
        val window = if (prefetchPaused) {
            visible
        } else {
            (visible + listOf(index + direction, index + 2 * direction, index - direction))
                .filter { it in pages.indices }.toSet()
        }

        cancelAutomaticRetriesExcept(visible)
        pending.keys.retainAll(window)
        window.forEach { enqueueIfNeeded(pages[it]) }
        holdersBeforeSelection.forEach(::enqueueIfNeeded)
        holdersBeforeSelection.clear()
        for ((pageIndex, running) in jobs.toMap()) {
            if (pageIndex !in window) cancel(running)
        }
        drainRequests()
    }

    @Synchronized
    fun setPrefetchPaused(paused: Boolean) {
        if (prefetchPaused == paused || isRecycled) return
        prefetchPaused = paused
        if (paused) {
            pending.keys.retainAll(visible)
            for ((pageIndex, running) in jobs.toMap()) {
                if (pageIndex !in visible) cancel(running)
            }
        } else {
            val pages = chapter.pages ?: return
            if (anchor in pages.indices) {
                val window = (visible + listOf(anchor + direction, anchor + 2 * direction, anchor - direction))
                    .filter { it in pages.indices }
                window.forEach { enqueueIfNeeded(pages[it]) }
            }
        }
        drainRequests()
    }

    @Synchronized
    override fun retryPage(page: ReaderPage) {
        if (isRecycled) return
        val running = jobs[page.index]
        if (running?.job?.isActive == true && page.status !is Page.State.Error) return
        page.status = Page.State.Queue
        pending[page.index] = Request(page)
        drainRequests()
    }

    @Synchronized
    fun retryPageAutomatically(page: ReaderPage): Boolean {
        if (isRecycled || page.index !in visible) return false
        val fallback = page.status as? Page.State.Error ?: return false
        page.status = Page.State.Queue
        pending[page.index] = Request(page, fallback)
        drainRequests()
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
            if (anchor >= 0) {
                enqueueIfNeeded(page)
                drainRequests()
            } else {
                holdersBeforeSelection.add(page)
            }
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
        if (isRecycled || page.status is Page.State.Error || page.status == Page.State.Ready) return
        if (prefetchPaused && page.index !in visible && page !in holdersBeforeSelection) return
        if (jobs[page.index]?.job?.isActive == true) return
        pending.putIfAbsent(page.index, Request(page))
    }

    private fun drainRequests() {
        if (isRecycled) return
        if (openingFinished && jobs.values.all { it.job.isActive }) {
            val displaced = komgaRequestToYield(pending.keys, jobs.keys, visible)
            if (displaced != null) {
                val running = jobs.getValue(displaced)
                if (running.request.previousError == null) pending[displaced] = running.request
                cancel(running)
                return // Completion releases the slot and drains the visible request first.
            }
        }
        while (true) {
            val index = if (!openingFinished) {
                openingIndex.takeIf { jobs.isEmpty() && it in pending }
            } else {
                nextKomgaPageRequest(pending.keys, jobs.keys, visible, prefetchPaused)
            } ?: return
            start(checkNotNull(pending.remove(index)))
        }
    }

    private fun start(request: Request) {
        val page = request.page
        val index = page.index
        val key = "$imageKey/$index"
        val opening = index == openingIndex
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Old images are read-only. New transfers always use the scoped key.
                val existing = legacyImageKey?.let { "$it/$index" }
                    ?.takeIf { !cache.isImageInCache(key) && cache.isImageInCache(it) }
                if (existing == null) transferPage(page, key)
                synchronized(this@KomgaPageLoader) {
                    ensureActive()
                    page.stream = { readCachedPage(page, existing ?: key) }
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
                if (opening) openingFinished = true
                drainRequests()
            }
        }
        job.start()
    }

    private fun readCachedPage(page: ReaderPage, key: String) = openKomgaCachedPage(cache.getImageFile(key)) {
        synchronized(this) {
            if (isRecycled) return@synchronized false
            if (page.status == Page.State.Ready) {
                page.status = Page.State.Queue
                pending[page.index] = Request(page)
                drainRequests()
            }
            true
        }
    }

    private suspend fun transferPage(page: ReaderPage, key: String) {
        cache.withImageWrite(key) {
            if (cache.isImageInCache(key)) return@withImageWrite
            val context = currentCoroutineContext()
            val generation = networkGeneration()
            synchronized(this) {
                context.ensureActive()
                page.progress = 0
                page.status = Page.State.DownloadImage
            }
            val networkFailure = { e: IOException ->
                if (e.canRetryKomgaRead()) KomgaTransportException(e, generation) else e
            }
            try {
                source.transferReaderImage(page, networkFailure) { response, checkActive ->
                    cache.putReaderImageToCache(key, response.body, networkFailure, checkActive)
                }
            } catch (error: HttpException) {
                // Only transport and HTTP failures enter the existing foreground retry loop.
                // In particular, writing the local cache can throw an unrelated IOException.
                throw error.asKomgaReadFailure(generation)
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

internal fun legacyChapterCacheKey(url: String, previous: String, scope: String, singleAccount: String?): String? {
    val id = url.substringAfterLast('/')
    val prefix = KomgaSource.BOOK_URL_PREFIX
    if (scope.isBlank() || scope != singleAccount || id.isBlank() ||
        url != "$prefix$scope/$id" || previous != "$prefix$id"
    ) return null
    return "$scope/$previous"
}

internal fun komgaRequestToYield(pending: Set<Int>, running: Set<Int>, visible: Set<Int>): Int? {
    if (running.size < 2 || visible.isEmpty() || running.any { it in visible } || visible.none { it in pending }) return null
    return running.toList().asReversed().maxByOrNull { index -> visible.minOf { kotlin.math.abs(index - it) } }
}

// Select from the live window whenever a transfer finishes or the reader turns a page.
internal fun nextKomgaPageRequest(
    pending: Set<Int>,
    running: Set<Int>,
    visible: Set<Int>,
    prefetchPaused: Boolean,
): Int? {
    if (running.size >= 2) return null
    val visibleRequest = visible.firstOrNull { it in pending && it !in running }
    if (visibleRequest != null) return visibleRequest
    if (prefetchPaused || running.any { it !in visible }) return null
    return pending.firstOrNull { it !in running }
}

internal fun openKomgaCachedPage(file: File, reload: () -> Boolean) = try {
    file.inputStream()
} catch (e: FileNotFoundException) {
    if (file.exists() || !reload()) throw e
    throw CancellationException("Komga page was evicted from the disk cache", e)
}
