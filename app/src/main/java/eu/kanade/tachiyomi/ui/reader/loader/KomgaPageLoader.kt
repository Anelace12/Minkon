package eu.kanade.tachiyomi.ui.reader.loader

import app.mihonsy.komga.source.KomgaSource
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.KomgaFileVersion
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.KomgaPageListException
import kotlinx.serialization.json.JsonPrimitive
import eu.kanade.tachiyomi.data.cache.CachedPageList
import eu.kanade.tachiyomi.data.cache.ChapterCache
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.domain.chapter.model.Chapter
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.UUID

/** A selected page drives the window. Binding an adjacent holder never shifts it. */
internal class KomgaPageLoader(
    private val chapter: ReaderChapter,
    private val source: KomgaSource,
    private val cache: ChapterCache = Injekt.get(),
    private val networkGeneration: () -> Long = { 0 },
    private val readerPaused: StateFlow<Boolean>? = null,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : PageLoader() {
    override var isLocal = false
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var openingFinished = false
    private val jobs = mutableMapOf<Int, RunningRequest>()
    private val pending = mutableMapOf<Int, Request>()
    private val holdersBeforeSelection = mutableSetOf<ReaderPage>()
    private var visible = emptySet<Int>()
    private var fileWindow = emptySet<Int>()
    private var anchor = -1
    private var openingIndex = -1
    private var readAhead = KomgaReadAhead()
    private val pace = KomgaTurnPace()
    private var prefetchPaused = false
    private var preloadOnly = false
    private val chapterKey = "${source.readerPartition}/${chapter.chapter.url}"
    private var imageKey = chapterKey
    private var legacyImageKey: String? = null
    private var fileVersion: KomgaFileVersion? = null
    private var attempted: Pair<Int, KomgaFileVersion?>? = null
    private var pendingSnapshot: CachedPageList? = null
    @Volatile private var snapshotChapter: Chapter? = null
    private var replacementTarget: Int? = null
    private val retryLock = Mutex()
    @Volatile private var stale: StalePages? = null
    // The cache generation already scopes images to the account and edition.
    // Old, unversioned page lists cannot safely identify a previous half.
    internal val splitEdition: String?
        get() = imageKey.takeIf { it != chapterKey && stale == null && !isRecycled }

    internal var fetchedPageCount = 0
        private set

    init {
        // Apply the current value before an IO cache hit can select its first page.
        // Later start/stop events run on main. Recycling cancels the subscription.
        if (readerPaused != null) {
            scope.launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
                readerPaused.collect(::setPrefetchPaused)
            }
        }
    }

    override suspend fun getPages(): List<ReaderPage> {
        val dbChapter = requireNotNull(chapter.chapter.toDomainChapter())
        fun cached(key: String) = try {
            val scoped = dbChapter.copy(url = key)
            cache.getPageSnapshot(scoped).takeIf { snapshot ->
                // Previous builds trusted the response order. Do not associate an old
                // image at this index with a different book or a repaired page number.
                val client = source.apiClient()
                val bookId = dbChapter.url.substringAfterLast('/')
                snapshot.pages.isNotEmpty() && snapshot.pages.indices.all { index ->
                    val page = snapshot.pages[index]
                    val url = client.pageImageUrl(bookId, index + 1)
                    page.index == index && page.url == url && page.imageUrl == url
                }
            }?.also { snapshotChapter = scoped }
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
        val version = KomgaNameCache.fileVersion(dbChapter.memo)
        fileVersion = cachedList?.fileVersion
        val fresh = if (cachedList == null) {
            attempted = count to version
            fetchPages(version)
        } else {
            refreshPages(cachedList.pages.size, count, version)
        }
        if (fresh != null && fresh.pages.isNotEmpty()) {
            stale = null
            legacyImageKey = null
            fetchedPageCount = fresh.pages.size
            if (cachedList?.pages?.size == fresh.pages.size) pendingSnapshot = fresh else saveSnapshot(fresh)
        }
        val selected = fresh ?: requireNotNull(cachedList)
        imageKey = selected.imageKey(chapterKey)
        fileVersion = selected.fileVersion
        return selected.pages.toReaderPages()
    }

    private fun List<Page>.toReaderPages() = mapIndexed { i, page -> ReaderPage(i, page.url, page.imageUrl) }

    private fun CachedPageList.imageKey(base: String) = imageGeneration?.let { "$base/pages/$it" } ?: base

    private suspend fun fetchPages(version: KomgaFileVersion?): CachedPageList {
        val generation = networkGeneration()
        val pages = try {
            source.getPageList(chapter.chapter)
        } catch (error: Exception) {
            throw error.asKomgaReadFailure(generation)
        }
        currentCoroutineContext().ensureActive()
        // A replaced volume can keep the same page URLs while all their contents change.
        // Old prefetch jobs keep their own keys and can never fill the new page list.
        return CachedPageList(pages, imageGeneration = UUID.randomUUID().toString(), fileVersion = version)
    }

    private fun saveSnapshot(snapshot: CachedPageList) {
        val scoped = requireNotNull(chapter.chapter.toDomainChapter()).copy(url = chapterKey)
        cache.putPageSnapshot(scoped, snapshot)
        snapshotChapter = scoped
    }

    /** A page list can predate a replacement under the same book ID. Only replace a usable
     * cached copy with a matching list. An unavailable server must not block offline opening. */
    private suspend fun refreshPages(actual: Int, expected: Int, version: KomgaFileVersion?): CachedPageList? {
        val count = expected.takeIf { it > 0 } ?: actual
        if (actual == count && version?.requiresRefresh(fileVersion) != true) return null
        if (attempted == (count to version)) return null
        attempted = count to version
        // Once a replacement is known, the old generation is read-only, even if
        // the page endpoint is down while individual images are still available.
        val replacement = StalePages(count, version, KomgaPageListException())
        stale = replacement
        return try {
            val fresh = withTimeoutOrNull(1_000L) { fetchPages(version) }
                ?: throw KomgaTransportException(SocketTimeoutException(), networkGeneration())
            fresh.takeIf { it.pages.size == count }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            stale = replacement.copy(failure = failure)
            null
        }
    }

    /** A verified book response may arrive after getPages, or after neighbor preload.
     * Swap the entire loader before selection so old in-flight work cannot claim a new page. */
    internal suspend fun reconcilePageCount(expected: Int, preloaded: Boolean, version: KomgaFileVersion? = null) {
        val previous = chapter.pages ?: return
        if (preloaded) attempted = null
        val currentVersion = version ?: KomgaNameCache.fileVersion(chapter.chapter.memo)
        val fresh = refreshPages(previous.size, expected, currentVersion) ?: return
        val sameCount = previous.size == fresh.pages.size
        if (!sameCount) saveSnapshot(fresh)
        val replacement = fresh.pages.toReaderPages().onEach { it.chapter = chapter }
        withContext(Dispatchers.Main.immediate) {
            if (isRecycled || chapter.pageLoader !== this@KomgaPageLoader || chapter.pages !== previous) {
                return@withContext
            }
            chapter.pageLoader = KomgaPageLoader(
                chapter, source, cache, networkGeneration, readerPaused, dispatcher, nowMs,
            ).also {
                it.fetchedPageCount = fresh.pages.size
                it.imageKey = fresh.imageKey(chapterKey)
                it.fileVersion = fresh.fileVersion
                it.snapshotChapter = snapshotChapter
                if (sameCount) it.pendingSnapshot = fresh
            }
            chapter.requestedPage = chapter.requestedPage.coerceIn(replacement.indices)
            chapter.state = ReaderChapter.State.Loaded(replacement)
            recycle()
        }
    }

    @Synchronized
    fun select(index: Int, visibleExtra: Int? = null, preloading: Boolean = false, singlePage: Boolean = false) {
        val pages = chapter.pages ?: return
        if (index !in pages.indices || isRecycled) return
        // A delayed preload must never displace a selection made by the viewer.
        if (preloading && anchor >= 0) return
        preloadOnly = preloading
        // A paused neighbor may not have started its opening request. If an actual
        // selection supersedes it, only that selection can release the opening slot.
        val opening = !openingFinished && openingIndex !in jobs
        if (opening) openingIndex = index
        val selected = setOfNotNull(index, visibleExtra?.takeIf { it in pages.indices })
        // One late image must not erase the user's pace. drainRequests still waits
        // for the visible page to become Ready before using any extra capacity.
        val page = pages[index]
        if (singlePage && visibleExtra == null && !preloading && !prefetchPaused && stale == null &&
            !page.hasSplitPage && (page.status == Page.State.Ready ||
                (page.status == Page.State.DownloadImage && jobs[index]?.request?.retry == false))
        ) {
            pace.select(index, nowMs(), networkGeneration())
        } else {
            pace.reset()
        }
        // A duplicate callback should not abort the extra transfer it just started.
        val retained = if (singlePage && selected == visible) readAhead.fifth else null
        readAhead = readAhead.move(if (opening) emptySet() else visible, selected, pages.indices)
        anchor = index
        visible = selected
        val window = if (preloadOnly && prefetchPaused) emptySet() else readAhead.window(visible, prefetchPaused)

        cancelAutomaticRetriesExcept(visible)
        enqueueWindow(pages, window)
        holdersBeforeSelection.forEach { enqueueIfNeeded(it) }
        holdersBeforeSelection.clear()
        for ((pageIndex, running) in jobs.toMap()) {
            if (pageIndex !in window && pageIndex != retained) cancel(running)
        }
        drainRequests()
    }

    @Synchronized
    fun setPrefetchPaused(paused: Boolean) {
        if (prefetchPaused == paused || isRecycled) return
        prefetchPaused = paused
        if (paused) {
            pace.reset()
            // A neighbor's first image has the same priority as a visible one
            // while reading, but is entirely speculative when the screen is off.
            val keep = if (preloadOnly) emptySet() else visible
            fileWindow = keep
            pending.keys.retainAll(keep)
            for ((pageIndex, running) in jobs.toMap()) {
                if (pageIndex !in keep) cancel(running)
            }
        } else {
            val pages = chapter.pages ?: return
            if (anchor in pages.indices) {
                enqueueWindow(pages, readAhead.window(visible, paused = false))
            }
        }
        drainRequests()
    }

    @Synchronized
    override fun retryPage(page: ReaderPage) {
        if (isRecycled) return
        val running = jobs[page.index]
        if (running?.job?.isActive == true && page.status !is Page.State.Error) return
        pace.reset()
        page.publishKomgaStatus(Page.State.Queue)
        pending[page.index] = Request(page, retry = true)
        drainRequests()
    }

    @Synchronized
    fun retryPageAutomatically(page: ReaderPage): Boolean {
        if (isRecycled || page.index !in visible) return false
        val fallback = page.status as? Page.State.Error ?: return false
        pace.reset()
        page.publishKomgaStatus(Page.State.Queue)
        pending[page.index] = Request(page, fallback, retry = true)
        drainRequests()
        return true
    }

    @Synchronized
    fun cancelAutomaticRetries(retainVisibility: Boolean = false) {
        pace.reset()
        if (!retainVisibility) {
            visible = emptySet()
            fileWindow = emptySet()
        }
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
            pending.remove(index)?.page?.publishKomgaStatus(fallback)
        }
        for ((index, running) in jobs.toMap()) {
            if (index !in retained && running.request.previousError != null) cancel(running)
        }
    }

    private fun cancel(running: RunningRequest) {
        if (!running.job.isActive) return
        val request = running.request
        if (request.page.status != Page.State.Ready && request.page.status !is Page.State.Error) {
            request.page.publishKomgaStatus(request.previousError ?: Page.State.Queue)
        }
        running.job.cancel()
    }

    private fun enqueueWindow(pages: List<ReaderPage>, window: Set<Int>) {
        pending.keys.retainAll(window)
        val previous = fileWindow
        fileWindow = window
        window.forEach { enqueueIfNeeded(pages[it], entering = it !in previous) }
    }

    private fun enqueueIfNeeded(page: ReaderPage, entering: Boolean = false) {
        if (isRecycled || page.status is Page.State.Error) return
        // A Ready slot outlives its disk file. Only probe on entry, through the same
        // bounded IO queue as normal fetches. A holder binding is never a new window.
        val recheck = page.status == Page.State.Ready
        if (recheck && (!entering || prefetchPaused || stale != null || page.stream !is CachedImage)) return
        if (prefetchPaused && page.index !in visible && page !in holdersBeforeSelection) return
        if (jobs[page.index]?.job?.isActive == true) return
        pending.putIfAbsent(page.index, Request(page, recheck = recheck))
    }

    // Start timing after the cache check and writer lock. Disk hits and waits
    // for another writer must not increase the number of concurrent transfers.
    private fun slowForwardTransfers(): Boolean {
        if (jobs.size !in NORMAL_TRANSFERS until MAX_TRANSFERS) return false
        val now = nowMs()
        val generation = networkGeneration()
        if (!pace.isFast(now, generation)) return false
        var slow = false
        for ((index, running) in jobs) {
            val started = running.networkStartMs ?: return false
            if (index !in readAhead.ahead || running.generation != generation || !running.job.isActive ||
                running.request.retry || running.request.recheck ||
                running.request.page.status != Page.State.DownloadImage
            ) return false
            if (now - started >= SLOW_TRANSFER_MS) slow = true
        }
        return slow
    }

    private fun drainRequests() {
        if (isRecycled || (preloadOnly && prefetchPaused)) return
        val pages = chapter.pages ?: return
        if (chapter.pageLoader?.let { it !== this } == true) return
        val parallel = readAhead.sequential && stale == null && visible.isNotEmpty() &&
            visible.all { pages[it].status == Page.State.Ready } &&
            readAhead.ahead.none { pages[it].status is Page.State.Error }
        val extraAhead = parallel && openingFinished && !prefetchPaused && !preloadOnly &&
            slowForwardTransfers() && visible.none { pages[it].hasSplitPage } &&
            readAhead.ahead.none { pages[it].hasSplitPage || pending[it]?.retry == true }
        while (true) {
            if (openingFinished && jobs.values.all { it.job.isActive }) {
                val displaced = komgaRequestToYield(pending.keys, jobs.keys, visible)
                if (displaced != null) {
                    val running = jobs.getValue(displaced)
                    val request = running.request
                    // A spare file only deserves a retry once the user reaches its normal window.
                    if (request.previousError == null && (!request.extraFile || displaced != readAhead.fifth)) {
                        pending[displaced] = request
                    }
                    cancel(running)
                    return // Completion releases the slot and drains the visible request first.
                }
            }
            val index = nextKomgaPageRequest(
                pending.keys, jobs.keys, visible, prefetchPaused,
                openingIndex = openingIndex.takeUnless { openingFinished },
                ahead = readAhead.priority,
                parallel = parallel,
                extraAhead = extraAhead,
            ) ?: break
            start(checkNotNull(pending.remove(index)))
        }
        // Four 300 ms turns leave little time to decode a page after a ~1 s
        // transfer. Use spare capacity for one more file, never another holder.
        // Do not queue it for later: a stopped or reversing reader won't need it.
        if (extraAhead && jobs.size < MAX_TRANSFERS) {
            val index = readAhead.fifth ?: return
            val page = pages.getOrNull(index) ?: return
            if (index !in jobs && index !in pending && page.status == Page.State.Queue && !page.hasSplitPage) {
                start(Request(page, extraFile = true))
            }
        }
    }

    private fun start(request: Request) {
        val page = request.page
        val index = page.index
        val opening = !openingFinished && index == openingIndex && !request.recheck
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (request.retry && stale != null) retryPageList(page)
                val key = transferPage(request, "$imageKey/$index")
                // A refreshed table alone cannot replace a usable offline edition.
                // Wait for the opening image, including on migration from unversioned caches.
                if (!request.recheck && index == (replacementTarget ?: openingIndex)) pendingSnapshot?.let { snapshot ->
                    ensureActive()
                    if (stale == null && snapshot.imageKey(chapterKey) == imageKey) {
                        saveSnapshot(snapshot)
                        pendingSnapshot = null
                    }
                }
                synchronized(this@KomgaPageLoader) {
                    ensureActive()
                    // InsertPage shares its parent's stream. A re-fill, including a
                    // move from the verified legacy key, must preserve that identity.
                    val stream = page.stream
                    if (stream is CachedImage) stream.key = key else page.stream = CachedImage(page, key)
                    if (needsStatus(request)) page.publishKomgaStatus(Page.State.Ready)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                synchronized(this@KomgaPageLoader) {
                    ensureActive()
                    if (!needsStatus(request)) return@synchronized
                    pace.reset()
                    page.publishKomgaStatus(Page.State.Error(e))
                }
            }
        }
        jobs[index] = RunningRequest(request, job)
        job.invokeOnCompletion {
            synchronized(this) {
                jobs.remove(index)
                // An interrupted neighbor may resume before its cancellation unwinds.
                // Keep its opening slot exclusive until that image has settled.
                if (opening) openingFinished = !job.isCancelled || index !in visible || page.status != Page.State.Queue
                drainRequests()
            }
        }
        job.start()
    }

    /** Never download into a known stale edition. A retry first has to recover a
     * complete page table. A different page count needs a chapter reopen. */
    private suspend fun retryPageList(page: ReaderPage) = retryLock.withLock {
        val old = stale ?: return@withLock
        val fresh = fetchPages(old.version)
        val pages = chapter.pages ?: throw CancellationException()
        if (fresh.pages.size != old.count || fresh.pages.size != pages.size) throw KomgaPageListException()
        val context = currentCoroutineContext()
        synchronized(this) {
            context.ensureActive()
            // An inserted half-page has its own stream and adapter slot. Like a
            // changed page count, a split layout must be rebuilt on reopen.
            if (stale !== old || chapter.pages !== pages || pages.any { it.hasSplitPage }) {
                throw KomgaPageListException()
            }
            jobs.toMap().forEach { (index, job) -> if (index != page.index) cancel(job) }
            pending.clear()
            pages.forEach(ReaderPage::resetForReplacement)
            imageKey = fresh.imageKey(chapterKey)
            legacyImageKey = null
            fileVersion = fresh.fileVersion
            fetchedPageCount = fresh.pages.size
            pendingSnapshot = fresh
            replacementTarget = page.index
            stale = null
            select(anchor, visible.firstOrNull { it != anchor })
        }
    }

    // A real stream miss can promote an in-flight check. The normal queued request
    // protects against cancellation; a completed check satisfies that request itself.
    private fun needsStatus(request: Request): Boolean {
        if (!request.recheck) return true
        val page = request.page
        if (page.status == Page.State.Ready) return false
        if (pending[page.index]?.retry == false) pending.remove(page.index)
        return true
    }

    private inner class CachedImage(val page: ReaderPage, @Volatile var key: String) : () -> InputStream {
        override fun invoke() = openKomgaCachedPage(cache.getImageFile(key)) {
            synchronized(this@KomgaPageLoader) {
                if (isRecycled || page.stream !== this) return@synchronized false
                if (page.status == Page.State.Ready) {
                    pace.reset()
                    page.publishKomgaStatus(Page.State.Queue)
                    pending[page.index] = Request(page)
                    drainRequests()
                }
                true
            }
        }
    }

    private suspend fun transferPage(request: Request, key: String): String =
        cache.withImageWrite(key) {
            val page = request.page
            if (cache.isImageInCache(key)) return@withImageWrite key
            // Old images are read-only. New transfers always use the scoped key.
            val legacy = legacyImageKey?.let { "$it/${page.index}" }
            if (legacy != null && cache.isImageInCache(legacy)) return@withImageWrite legacy
            stale?.let { throw it.failure }
            val context = currentCoroutineContext()
            val generation = networkGeneration()
            synchronized(this) {
                context.ensureActive()
                jobs[page.index]?.let {
                    it.generation = generation
                    it.networkStartMs = nowMs()
                }
                if (!request.recheck || page.status != Page.State.Ready) {
                    page.progress = 0
                    page.publishKomgaStatus(Page.State.DownloadImage)
                }
            }
            val networkFailure = { e: IOException ->
                if (e.canRetryKomgaRead()) KomgaTransportException(e, generation) else e
            }
            try {
                source.transferReaderImage(page, networkFailure) { response, checkActive ->
                    val type = (response.header("Content-Type") ?: response.body.contentType()?.toString())
                        ?.substringBefore(';')?.trim()?.lowercase().orEmpty()
                    if (type == "text/html" || type == "application/xhtml+xml" ||
                        type.endsWith("/json") || type.endsWith("+json")
                    ) throw IOException("Expected a page image")
                    checkActive()
                    snapshotChapter?.let(cache::touchPageSnapshot)
                    cache.putReaderImageToCache(key, response.body, networkFailure) {
                        checkActive()
                        stale?.let { throw it.failure }
                    }
                }
            } catch (error: HttpException) {
                // Only transport and HTTP failures enter the existing foreground retry loop.
                // In particular, writing the local cache can throw an unrelated IOException.
                throw error.asKomgaReadFailure(generation)
            }
            key
        }

    @Synchronized
    override fun recycle() {
        super.recycle()
        holdersBeforeSelection.clear()
        pending.clear()
        scope.cancel()
    }

    private data class StalePages(val count: Int, val version: KomgaFileVersion?, val failure: Exception)
    private data class Request(
        val page: ReaderPage,
        val previousError: Page.State.Error? = null,
        val retry: Boolean = false,
        val extraFile: Boolean = false,
        val recheck: Boolean = false,
    )
    private class RunningRequest(val request: Request, val job: Job) {
        var networkStartMs: Long? = null
        var generation = 0L
    }
}

private const val NORMAL_TRANSFERS = 2
private const val MAX_TRANSFERS = 4
private const val SLOW_TRANSFER_MS = 450L
private const val FAST_TURN_MS = 450L

/** A pair of quick physical steps. No timer is scheduled while the user is idle. */
internal class KomgaTurnPace {
    private var last = -1
    private var direction = 0
    private var lastMs = 0L
    private var generation = 0L
    private var fast = false

    fun reset() {
        last = -1
        direction = 0
        fast = false
    }

    fun select(index: Int, now: Long, network: Long) {
        if (network != generation) reset()
        if (last == index) return
        val step = if (last >= 0 && now - lastMs in 0..FAST_TURN_MS) index - last else 0
        fast = (step == 1 || step == -1) && step == direction
        direction = step
        last = index
        lastMs = now
        generation = network
    }

    fun isFast(now: Long, network: Long) =
        fast && generation == network && now - lastMs in 0..FAST_TURN_MS
}

// On a reversal or layout change, let a missing visible page take a free
// slot while the expanded queue drains. Never cancel three transfers to
// make one slot available, or consume this space for a speculative request.
private fun visibleTransferLimit(running: Int) = if (running > NORMAL_TRANSFERS) MAX_TRANSFERS else NORMAL_TRANSFERS

internal fun legacyChapterCacheKey(url: String, previous: String, scope: String, singleAccount: String?): String? {
    val id = url.substringAfterLast('/')
    val prefix = KomgaSource.BOOK_URL_PREFIX
    if (scope.isBlank() || scope != singleAccount || id.isBlank() ||
        url != "$prefix$scope/$id" || previous != "$prefix$id"
    ) return null
    return "$scope/$previous"
}

internal fun komgaRequestToYield(pending: Set<Int>, running: Set<Int>, visible: Set<Int>): Int? {
    if (running.size < visibleTransferLimit(running.size) || visible.none { it in pending && it !in running }) return null
    // In the ordinary two-slot queue a spread with one visible transfer already
    // running can wait for its other half without aborting a retained neighbor.
    if (running.size == NORMAL_TRANSFERS && running.any { it in visible }) return null
    return running.toList().asReversed().filterNot { it in visible }
        .maxByOrNull { index -> visible.minOf { kotlin.math.abs(index - it) } }
}

/** Physical file order is independent of swipe direction. A split half or a
 * repeated selection must not change the direction or reset a run of turns. */
internal class KomgaReadAhead(
    private val direction: Int = 1,
    val sequential: Boolean = false,
    val ahead: List<Int> = emptyList(),
    private val behind: Int? = null,
    opening: Boolean = false,
) {
    // After the opening image, keep the old order for the two nearest pages
    // and the previous page. Use idle time to fill the rest of the forward window.
    val priority = if (opening) ahead.take(2) + listOfNotNull(behind) + ahead.drop(2) else ahead
    val fifth: Int? get() = if (sequential && ahead.size == 4) ahead.last() + direction else null

    fun move(previous: Set<Int>, selected: Set<Int>, indices: IntRange): KomgaReadAhead {
        if (previous == selected) return this
        val step = when {
            previous.isEmpty() -> 1
            selected.min() > previous.max() -> 1
            selected.max() < previous.min() -> -1
            else -> direction
        }
        val first = if (step > 0) selected.min() else selected.max()
        val last = if (step > 0) selected.max() else selected.min()
        val adjacent = first - step in previous
        val distance = if (previous.isEmpty() || adjacent) 4 else 2
        return KomgaReadAhead(
            step,
            adjacent,
            (1..distance).map { last + it * step }.filter { it in indices },
            (first - step).takeIf { it in indices },
            opening = previous.isEmpty(),
        )
    }

    fun window(visible: Set<Int>, paused: Boolean): Set<Int> =
        if (paused || visible.isEmpty()) visible else visible + priority + listOfNotNull(behind)
}

// Select from the live window whenever a transfer finishes or the reader turns a page.
internal fun nextKomgaPageRequest(
    pending: Set<Int>,
    running: Set<Int>,
    visible: Set<Int>,
    prefetchPaused: Boolean,
    openingIndex: Int? = null,
    ahead: List<Int> = emptyList(),
    parallel: Boolean = false,
    extraAhead: Boolean = false,
): Int? {
    if (running.size >= MAX_TRANSFERS) return null
    // Start the opening image alone. If the reader turns away before it arrives,
    // let the new visible page use the free slot without waiting for the old one.
    if (openingIndex != null && openingIndex in visible) {
        return openingIndex.takeIf { running.isEmpty() && it in pending }
    }
    val visibleRequest = visible.firstOrNull { it in pending && it !in running }
    if (visibleRequest != null) return visibleRequest.takeIf { running.size < visibleTransferLimit(running.size) }
    if (openingIndex != null || prefetchPaused) return null
    val next = ahead.firstOrNull { it in pending && it !in running }
    if (running.size >= NORMAL_TRANSFERS) return next.takeIf { parallel && extraAhead }
    // A second speculative slot is only for a page in the current direction.
    // A retained transfer can finish even if the reader just reversed course.
    if (running.any { it !in visible } && (!parallel || next == null)) return null
    return next ?: pending.firstOrNull { it !in running }
}

internal fun openKomgaCachedPage(file: File, reload: () -> Boolean) = try {
    file.inputStream()
} catch (e: FileNotFoundException) {
    // A silent refill can commit between open() and the existence check.
    // Try that file once before surfacing a genuine access failure.
    when {
        file.exists() -> file.inputStream()
        reload() -> throw CancellationException("Komga page was evicted from the disk cache", e)
        else -> throw e
    }
}
