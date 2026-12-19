package eu.kanade.tachiyomi.ui.reader

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.ColorInt
import androidx.annotation.IntRange
import androidx.compose.runtime.Immutable
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaFileVersion
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.backup.KomihoSync
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.webdav.ChapterPageCountMemo
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import app.mihonsy.komga.data.KomgaPageListException
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.model.toDbChapter
import eu.kanade.domain.manga.interactor.SetMangaViewerFlags
import eu.kanade.domain.manga.model.readerOrientation
import eu.kanade.domain.manga.model.readingMode
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadManagerHandle
import eu.kanade.tachiyomi.data.download.DownloadPendingDeleter
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.saver.Image
import eu.kanade.tachiyomi.data.saver.ImageSaver
import app.mihonsy.komga.data.storage.MinkonFolder
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.chapter.ChapterDirectoryProgress
import eu.kanade.tachiyomi.ui.reader.chapter.ReaderChapterItem
import eu.kanade.tachiyomi.ui.reader.chapter.chapterDirectoryPosition
import eu.kanade.tachiyomi.ui.reader.chapter.chapterProgressPage
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.loader.DownloadPageLoader
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.util.storage.CbzCrypto
import mihon.core.common.archive.ArchivePasswordException
import mihon.core.common.archive.RemoteScheme
import eu.kanade.tachiyomi.util.pdf.PdfPasswordException
import eu.kanade.tachiyomi.util.pdf.PdfPasswordHolder
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import eu.kanade.tachiyomi.ui.reader.setting.effectiveReaderFlag
import eu.kanade.tachiyomi.ui.reader.setting.replaceReaderFlag
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.L2RPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.splitSideFor
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import eu.kanade.tachiyomi.util.chapter.filterDownloaded
import eu.kanade.tachiyomi.util.chapter.removeDuplicates
import eu.kanade.tachiyomi.util.editCover
import eu.kanade.tachiyomi.util.lang.byteSize
import eu.kanade.tachiyomi.util.lang.takeBytes
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.DiskUtil.MAX_FILE_NAME_BYTES
import eu.kanade.tachiyomi.util.storage.cacheImageDir
import eu.kanade.tachiyomi.util.defaultReaderType
import eu.kanade.tachiyomi.util.mangaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import tachiyomi.core.common.preference.toggle
import tachiyomi.core.common.storage.UniFileTempFileManager
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.launchNonCancellable
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.decoder.ImageDecoder
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.BookmarkItem
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.BookmarkRepository
import tachiyomi.domain.download.service.DownloadPreferences
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.history.interactor.UpsertHistory
import tachiyomi.domain.history.model.HistoryUpdate
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Collections
import java.util.HashSet
import app.mihonsy.komga.data.KomgaDbBridge
import app.mihonsy.komga.data.includingOpenBook
import app.mihonsy.komga.data.inReaderOrder
import app.mihonsy.komga.data.readerScope
import app.mihonsy.komga.data.sync.ProgressJournal
import app.mihonsy.komga.data.sync.BookProgress
import app.mihonsy.komga.data.sync.Position
import app.mihonsy.komga.data.sync.forServerPageCount
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaRecovery
import eu.kanade.tachiyomi.ui.reader.loader.KomgaTransportException
import eu.kanade.tachiyomi.ui.reader.loader.komgaReaderRoute
import eu.kanade.tachiyomi.ui.reader.loader.komgaReaderRoutes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Main-thread ownership. Rotation replaces the waiter, while finishing closes the reader. */
internal class ReaderOpening(private val scope: CoroutineScope) {
    private var pending: Deferred<Result<Boolean>>? = null
    var delivered = false
        private set
    var closed = false
        private set

    suspend fun await(load: suspend () -> Result<Boolean>): Result<Boolean> {
        requireOpen()
        if (delivered) return Result.success(true)
        val request = pending ?: scope.async { load() }.also { pending = it }
        val result = request.await()
        requireOpen()
        delivered = true
        pending = null
        return result
    }

    fun close() {
        closed = true
        pending?.cancel()
    }

    fun requireOpen() {
        if (closed) throw CancellationException("Reader closed")
    }

    /** Until installViewer acquires its own references, the load owns its loader. */
    suspend fun <T> withChapter(chapter: ReaderChapter, load: suspend () -> T): T {
        requireOpen()
        chapter.ref()
        try {
            return load()
        } finally {
            chapter.unref()
        }
    }
}

/** ChapterLoader sets Loading before dispatching to IO. Cancellation before that block
 * starts must not strand a later directory jump waiting for a loader that never ran. */
internal suspend fun ReaderChapter.loadKomgaPages(load: suspend () -> Unit) {
    stateFlow.first { it != ReaderChapter.State.Loading }
    try {
        load()
    } finally {
        if (state == ReaderChapter.State.Loading) state = ReaderChapter.State.Wait
    }
}

/** Hold an extra reference on the main thread while getPages runs on IO. A new directory
 * may retire this neighbor before the preload returns. A stale viewer must not resurrect it. */
internal suspend fun ViewerChapters?.preloadNeighbor(chapter: ReaderChapter, load: suspend () -> Unit) {
    if (chapter !== this?.nextChapter && chapter !== this?.prevChapter) return
    if (chapter.state == ReaderChapter.State.Loading || chapter.state is ReaderChapter.State.Loaded) return
    chapter.ref()
    try {
        chapter.loadKomgaPages(load)
    } finally {
        chapter.unref()
    }
}

/** Only the main thread changes viewer ownership. A StateFlow update lambda may be retried
 * when a background setting or progress write races this change. Keep ref counts outside it. */
internal fun MutableStateFlow<ReaderViewModel.State>.installViewer(
    chapters: ViewerChapters,
    progress: Map<String, ChapterDirectoryProgress>? = null,
) {
    val previous = value.viewerChapters
    chapters.ref()
    update {
        it.copy(
            viewerChapters = chapters,
            komgaDirectoryProgress = progress ?: it.komgaDirectoryProgress,
            chapterListRevision = if (progress == null) it.chapterListRevision else it.chapterListRevision + 1,
        )
    }
    previous?.unref()
}

/**
 * Komiho 诊断：自动条漫切换 / viewer 重建的日志 tag（与条漫 holder 的 `Waifu2xWebtoon` 同名，
 * 一起 grep 即可看到「检测命中 → 重建 viewer → 页面重算」的完整时序）。
 */
private const val KOMIHA_AUTOWEBTOON_TAG = "Waifu2xWebtoon"

/**
 * Presenter used by the activity to perform background operations.
 */
class ReaderViewModel @JvmOverloads constructor(
    private val savedState: SavedStateHandle,
    private val sourceManager: SourceManager = Injekt.get(),
    private val downloadManagerHandle: DownloadManagerHandle = Injekt.get(),
    private val downloadProvider: DownloadProvider = Injekt.get(),
    private val tempFileManager: UniFileTempFileManager = Injekt.get(),
    private val imageSaver: ImageSaver = Injekt.get(),
    val readerPreferences: ReaderPreferences = Injekt.get(),
    private val basePreferences: BasePreferences = Injekt.get(),
    private val downloadPreferences: DownloadPreferences = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val getChaptersByMangaId: GetChaptersByMangaId = Injekt.get(),
    private val getNextChapters: GetNextChapters = Injekt.get(),
    private val upsertHistory: UpsertHistory = Injekt.get(),
    private val updateChapter: UpdateChapter = Injekt.get(),
    private val setMangaViewerFlags: SetMangaViewerFlags = Injekt.get(),
    private val getIncognitoState: GetIncognitoState = Injekt.get(),
    private val libraryPreferences: LibraryPreferences = Injekt.get(),
    // SY -->
    private val uiPreferences: UiPreferences = Injekt.get(),
    private val bookmarkRepository: BookmarkRepository = Injekt.get(),
    // SY <--
) : ViewModel() {

    private val downloadManager: DownloadManager by downloadManagerHandle
    private val downloadCache: DownloadCache by lazy { Injekt.get() }

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val opening = ReaderOpening(viewModelScope)
    private val closingReader get() = opening.closed

    private val komgaRecovery = KomgaRecovery()
    // Opening, preloaded and replacement chapters can start image requests before
    // the viewer selects them. All of them follow the same activity lifecycle.
    private val readerPrefetchPaused = MutableStateFlow(false)
    private var komgaNetworkMonitor: Job? = null
    private var visibleKomgaLoader: KomgaPageLoader? = null
    private val visibleKomgaPages = mutableMapOf<ReaderPage, Job>()
    private val openingRetry = MutableStateFlow(0L)
    private var openingRecoveryJob: Job? = null
    private val _komgaOpeningRecovery = MutableStateFlow<KomgaOpeningRecovery?>(null)
    internal val komgaOpeningRecovery = _komgaOpeningRecovery.asStateFlow()
    internal val komgaConnectionState = komgaRecovery.state.asStateFlow()
    private val committedKomgaBook = MutableStateFlow<String?>(null)
    internal val komgaResumeBook = committedKomgaBook.asStateFlow()
    internal val komgaResume = KomgaResumeSession()
    internal val isKomgaNetworkConnected get() = komgaRecovery.state.value.network != null
    private var komgaFlushTimer: Job? = null
    private var komgaPagesSinceSync = 0
    @Volatile
    private var lastKomgaSyncElapsedMs = 0L
    @Volatile
    private var lastPendingKomgaBookKey: String? = null

    internal data class KomgaOpeningRecovery(val page: Int, val busy: Boolean, val failure: Throwable?)

    internal fun setKomgaReaderForeground(foreground: Boolean) {
        if (komgaNetworkMonitor != null && foreground) {
            komgaRecovery.updateNetwork(Injekt.get<Application>().komgaReaderRoute())
        }
        komgaRecovery.setForeground(foreground)
        if (foreground) {
            scheduleProgressDraw()
        } else {
            progressDraw?.removeListener()
            progressDraw = null
        }
        if (!foreground) visibleKomgaLoader?.cancelAutomaticRetries(retainVisibility = true)
    }

    internal fun setReaderPrefetchPaused(paused: Boolean) {
        readerPrefetchPaused.value = paused
        (state.value.viewer as? PagerViewer)?.setPrefetchPaused(paused)
    }

    internal fun retryKomgaOpening() {
        if (_komgaOpeningRecovery.value?.busy == false) openingRetry.update { it + 1 }
    }

    internal fun clearVisibleKomgaPages() {
        renderedProgress.deselect()
        visibleKomgaLoader?.cancelAutomaticRetries()
        visibleKomgaLoader = null
        visibleKomgaPages.values.forEach { it.cancel() }
        visibleKomgaPages.clear()
    }

    internal fun refreshVisibleKomgaPages(page: ReaderPage, extra: ReaderPage?) {
        val pageLoader = page.chapter.pageLoader as? KomgaPageLoader
        if (visibleKomgaLoader !== pageLoader) {
            clearVisibleKomgaPages()
            visibleKomgaLoader = pageLoader
        }
        // A layout change can re-pair pages without moving the first page.
        renderedProgress.select(page, extra)?.let { commitRendered(page, it) }
        if (pageLoader == null) return
        val other = extra?.takeIf { it !is InsertPage && it.chapter === page.chapter }
        val singlePage = (state.value.viewer as? PagerViewer)?.config?.doublePages == false &&
            extra == null && page !is InsertPage && !page.hasSplitPage
        pageLoader.select(page.index, other?.index, singlePage = singlePage)
        val targets = listOfNotNull(page.physicalPage, other)
        val iterator = visibleKomgaPages.iterator()
        while (iterator.hasNext()) {
            val (old, job) = iterator.next()
            if (targets.none { it === old }) {
                job.cancel()
                iterator.remove()
            }
        }
        for (target in targets) {
            visibleKomgaPages.getOrPut(target) {
                viewModelScope.launch {
                    komgaRecovery.recoverPage(target.statusFlow) { pageLoader.retryPageAutomatically(target) }
                }
            }
        }
    }

    // SY --> Komiho: 非流化缓存（远程整本下载）进度（值域 0f..1f，null = 无进度/转圈）。
    // 由 ChapterLoader 的 onCacheProgress 写入，ReaderActivity 收集后驱动加载指示器。
    private val _chapterCacheProgress = MutableStateFlow<Float?>(null)
    val chapterCacheProgress = _chapterCacheProgress.asStateFlow()

    // 非流化缓存是否正在进行（远程整本下载中）：驱动进度环下方「正在缓存」文案。
    // 由 ChapterLoader 的 onCacheProgress 置 true，章节加载结束 / 开始时置 false。
    private val _chapterCaching = MutableStateFlow(false)
    val chapterCaching = _chapterCaching.asStateFlow()

    // 普通打开书籍窗口（章节列表已就绪、首图仍在解码 / 图像增强中）：首图真正绘制完成后由
    // ReaderActivity.onPageLoaded 置 false。期间指示器保留「正在打开」文案，覆盖图像加强解码那截黑屏。
    private val _chapterOpening = MutableStateFlow(false)
    val chapterOpening = _chapterOpening.asStateFlow()

    // Komiho: 记录触发「正在打开」窗口的章节 id。首图就绪收起提示时不再依赖 currentChapter 时序
    // —— 条漫自动追加下一章 / 跨章切换时 currentChapter 切换晚于下一章首页渲染，用 currentChapter
    // 守卫会漏判导致提示残留（表现为「正在打开」出现在下一章图上很久才消失）。
    private var _openingChapterId: Long? = null
    val openingChapterId: Long? get() = _openingChapterId

    /** 首图已绘制完成，结束「正在打开」窗口。 */
    fun notifyFirstPageRendered() {
        _chapterOpening.value = false
        _openingChapterId = null
    }
    // SY <--

    // SY --> Komiho: 加密本密码输入：暂存待重载章节与起始页
    private var archivePasswordChapter: ReaderChapter? = null
    private var archivePasswordPage: Int? = null
    // SY <--

    private val eventChannel = Channel<Event>()
    val eventFlow = eventChannel.receiveAsFlow()

    /**
     * The manga loaded in the reader. It can be null when instantiated for a short time.
     */
    val manga: Manga?
        get() = state.value.manga

    /**
     * The chapter id of the currently loaded chapter. Used to restore from process kill.
     */
    private val restoredFrame = savedState.get<LongArray>("rendered_chapter_page")
    private var chapterId = -1L
    private val history = DisplayedChapterHistory()

    /**
     * The visible page index of the currently loaded chapter. Used to restore from process kill.
     */
    private var chapterPageIndex = -1

    /**
     * Komiho: 本次进入章节后「第一次上报的页」。
     *
     * 用来判断用户有没有真的开始读：仍停在这一页，才允许被远端同步来的进度带着跳页；
     * 已经翻过页就绝不跳（读到一半被拽走会很突兀）。-1 = 还没上报过。
     */
    private var sessionStartPage = -1

    /**
     * The chapter loader for the loaded manga. It'll be null until [manga] is set.
     */
    private var loader: ChapterLoader? = null

    private var chapterToDownload: Download? = null

    private val unfilteredChapterList by lazy {
        val manga = manga!!
        val chapters = runBlocking { getChaptersByMangaId.await(manga.id, applyScanlatorFilter = false) }
        val selected = chapters.firstOrNull { it.id == chapterId }
        if (selected == null) emptyList() else chapters.inReadingScope(selected)
    }

    // The same account boundary applies to navigation and marking duplicate volumes read.
    private fun List<Chapter>.inReadingScope(selected: Chapter): List<Chapter> {
        if (!selected.url.startsWith(RemoteScheme.WEBDAV)) return this
        val accepts = WebDavConnectionStore.readerScope(selected.url)
        return filter { accepts(it.url) }
    }

    /**
     * Chapter list for the active manga. It's retrieved lazily and should be accessed for the first
     * time in a background thread to avoid blocking the UI.
     */
    private val initialChapters by lazy { loadReaderChapters() }
    private val chapterSwitch = Mutex()
    // Main-thread snapshot, without the temporary exception for a removed open book.
    private var onlineChapters: List<ReaderChapter>? = null
    @Volatile private var expandedChapters: List<ReaderChapter>? = null
    private val chapterList get() = expandedChapters ?: initialChapters
    private fun loadReaderChapters(onlineUrls: Set<String>? = null): List<ReaderChapter> {
        val manga = manga!!
        val selectedId = state.value.currentChapter?.chapter?.id ?: chapterId
        // Komiho: 打开阅读器时列一次目录，用来剔除「DB 里还有、文件已被删/移走」的章节。
        val existingLocalChapters = localExistingChapterUrls(manga)
        // SY -->
        val storedChapters = runBlocking {
            getChaptersByMangaId.await(manga.id, applyScanlatorFilter = true)
        }
        fun isChapterDownloaded(chapter: Chapter): Boolean {
            return downloadCache.isChapterDownloaded(
                chapterName = chapter.name,
                chapterScanlator = chapter.scanlator,
                chapterUrl = chapter.url,
                mangaTitle = manga.ogTitle,
                sourceId = manga.source,
                skipCache = false,
            )
        }
        // SY <--

        val selectedChapter = storedChapters.find { it.id == selectedId }
            ?: error("Requested chapter of id $selectedId not found in chapter list")
        val chapters = storedChapters.inReadingScope(selectedChapter)

        val chaptersForReader = when {
            (readerPreferences.skipRead.get() || readerPreferences.skipFiltered.get()) -> {
                val filteredChapters = chapters.filterNot {
                    when {
                        readerPreferences.skipRead.get() && it.read -> true
                        readerPreferences.skipFiltered.get() -> {
                            (manga.unreadFilterRaw == Manga.CHAPTER_SHOW_READ && !it.read) ||
                                (manga.unreadFilterRaw == Manga.CHAPTER_SHOW_UNREAD && it.read) ||
                                // SY -->
                                (
                                    manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_DOWNLOADED &&
                                        !isChapterDownloaded(it)
                                    ) ||
                                (
                                    manga.downloadedFilterRaw == Manga.CHAPTER_SHOW_NOT_DOWNLOADED &&
                                        isChapterDownloaded(it)
                                    ) ||
                                // SY <--
                                (manga.bookmarkedFilterRaw == Manga.CHAPTER_SHOW_BOOKMARKED && !it.bookmark) ||
                                (manga.bookmarkedFilterRaw == Manga.CHAPTER_SHOW_NOT_BOOKMARKED && it.bookmark)
                        }
                        else -> false
                    }
                }

                if (filteredChapters.any { it.id == selectedId }) {
                    filteredChapters
                } else {
                    filteredChapters + listOf(selectedChapter)
                }
            }
            else -> chapters
        }

        return chaptersForReader
            .filter { onlineUrls == null || it.url in onlineUrls }
            .inReaderOrder(manga)
            .run {
                if (readerPreferences.skipDupe.get()) {
                    removeDuplicates(selectedChapter)
                } else {
                    this
                }
            }
            .run {
                if (basePreferences.downloadedOnly.get()) {
                    filterDownloaded(manga)
                } else {
                    this
                }
            }
            // Komiho: 本地章节的文件已被删除/移走时，从阅读器的相邻章节序列里剔除 —— 否则
            // 「下一章」仍指向一个不存在的文件，翻到卷末直接报错。判不了（目录列不出来 /
            // 远程章节）的一律保留，见 [localExistingChapterUrls]。
            // DB 记录本身仍由「更新库 / 下拉刷新书籍」同步，这里只修阅读器内的导航序列。
            .filter { existingLocalChapters == null || chapterExistsLocally(it.url, existingLocalChapters) }
            .map { it.toDbChapter() }
            .map(::ReaderChapter)
    }

    /**
     * Komiho: 本地漫画目录里「实际存在」的章节 url 集合；null = 无法判定。
     *
     * 一次目录列举即可，不能直接 `File(url).exists()`：仅 SAF 授权（未拿「所有文件访问」）时，
     * 真实路径用 File API 一律访问不到，整个书架都会被误判成「已删除」。远程章节（webdav/smb）
     * 不在本地目录里，由 [chapterExistsLocally] 单独放行。
     */
    private fun localExistingChapterUrls(manga: Manga): Set<String>? {
        val source = sourceManager.get(manga.source) as? LocalSource ?: return null
        return runCatching { source.existingChapterUrls(manga.toSManga()) }.getOrNull()
    }

    private fun chapterExistsLocally(url: String, existing: Set<String>): Boolean =
        RemoteScheme.isRemote(url) || url in existing

    private val incognitoMode: Boolean by lazy { getIncognitoState.await(manga?.source) }
    private val splitResume = KomgaSplitResume { chapter, token ->
        KomgaSplitResume.write(Injekt.get<Application>(), chapter, token)
    }

    internal fun openingSplitToken(initial: String?): String? {
        if (manga?.source != KomgaSource.ID || incognitoMode) return null
        // The last confirmed frame (and the launch intent) may still belong to the previous book.
        directoryOpen?.let { return it.halfFor(getCurrentChapter()) }
        // A freshly drawn first half must win over a stale second-half intent after rotation.
        return KomgaSplitResume.opening(
            initial, savedState.contains("rendered_chapter_page"), savedState[KomgaSplitResume.SAVED_HALF],
        )
    }

    private val downloadAheadAmount = downloadPreferences.autoDownloadWhileReading.get()

    init {
        // To save state
        state.map { it.viewerChapters?.currChapter }
            .distinctUntilChanged()
            .filterNotNull()
            // SY -->
            .drop(1) // allow the loader to set the first page and chapter id
            // SY <-
            .onEach { currentChapter ->
                // ChapterLoader already chose this chapter's own page. Never copy the previous index.
                chapterId = currentChapter.chapter.id!!
            }
            .launchIn(viewModelScope)

        // SY -->
        state.mapLatest { it.ehAutoscrollFreq }
            .distinctUntilChanged()
            .drop(1)
            .onEach { text ->
                val parsed = text.toDoubleOrNull()

                if (parsed == null || parsed <= 0 || parsed > 9999) {
                    readerPreferences.autoscrollInterval.set(-1f)
                    mutableState.update { it.copy(isAutoScrollEnabled = false) }
                } else {
                    readerPreferences.autoscrollInterval.set(parsed.toFloat())
                    mutableState.update { it.copy(isAutoScrollEnabled = true) }
                }
            }
            .launchIn(viewModelScope)
        // SY <--
    }

    override fun onCleared() {
        opening.close()
        val currentChapters = state.value.viewerChapters
        if (currentChapters != null) {
            currentChapters.unref()
            chapterToDownload?.let {
                downloadManager.addDownloadsToStartOfQueue(listOf(it))
            }
        }
        // SY --> Komiho: 关闭阅读器清空 PDF 密码（session 级记忆）
        PdfPasswordHolder.current = null
        syncReadingProgress()
    }

    private fun flushKomgaProgress(afterIdle: Boolean = false) {
        val pendingKomgaKey = lastPendingKomgaBookKey
        if (pendingKomgaKey != null) {
            komgaFlushTimer?.cancel()
            komgaFlushTimer = null
            lastPendingKomgaBookKey = null
            komgaPagesSinceSync = 0
            lastKomgaSyncElapsedMs = SystemClock.elapsedRealtime()
            runCatching { ProgressJournal(Injekt.get<Application>()).flushPending(pendingKomgaKey, afterIdle) }
        }
    }

    /**
     * Komiho: 触发条件「章节阅读后」——把当前章节的进度推去 WebDAV 同步备份。
     *
     * 只有 WebDAV / SMB / 115 的进度会进备份（本地文件不参与）。
     *
     * **`onPause` 与 `onCleared` 都要调用**：用户「看完放一边、屏幕自动熄灭」时
     * Activity 只走 onPause，ViewModel 不清理 —— 只在 onCleared 里推的话，进度根本没上传，
     * 换台设备打开还是旧页。内部有节流/串行，重复调用不会重复上传。
     */
    fun syncReadingProgress() {
        splitResume.flush()
        progressWrites.submit { flushKomgaProgress() }
        val readUrl = state.value.viewerChapters?.currChapter?.chapter?.url ?: return
        if (!KomihoSync.syncableSourceUrl(readUrl)) return
        runCatching { KomihoSync.autoSync(Injekt.get<Application>(), KomihoSync.TRIGGER_CHAPTER_READ) }
    }

    /**
     * Komiho: 同步把进度更新到更靠后时，让阅读器跟随跳页。
     *
     * 触发时机有两处（都必要）：`onResume`（多设备切前台，同步可能早已完成）与
     * `KomihoSync.progressSynced`（同步晚于恢复时才补上）。
     *
     * 三个守卫，缺一个都会变成「读着读着被拽走」：
     *  1. 只在**用户这次还没翻页**时生效（`chapterPageIndex == sessionStartPage`）；
     *  2. 只**前进**不后退（`latest > 当前页`）；
     *  3. 落点必须在**本章页数范围内**（远端记的页可能比本地版本多）。
     */
    fun maybeFollowRemoteProgress() {
        val viewerChapters = state.value.viewerChapters ?: return
        val readerChapter = viewerChapters.currChapter
        if (!KomihoSync.syncableSourceUrl(readerChapter.chapter.url)) return
        if (sessionStartPage < 0 || chapterPageIndex != sessionStartPage) return
        val pages = readerChapter.pages ?: return
        val chapterId = readerChapter.chapter.id ?: return
        viewModelScope.launchIO {
            val latest = runCatching {
                Injekt.get<tachiyomi.domain.chapter.repository.ChapterRepository>()
                    .getChapterById(chapterId)
                    ?.lastPageRead
                    ?.toInt()
            }.getOrNull() ?: return@launchIO
            // 协程恢复时用户可能已经翻页（或换了章），二次确认再决定跳不跳。
            if (chapterPageIndex != sessionStartPage) return@launchIO
            if (latest <= chapterPageIndex || latest >= pages.size) return@launchIO
            // 就地更新内存里的进度，随后让 viewer 跳过去（落库仍由正常翻页流程负责）。
            readerChapter.chapter.last_page_read = latest
            readerChapter.requestedPage = latest
            eventChannel.send(Event.JumpToPage(latest))
            logcat {
                "[ReaderSync] 跟随远端进度：$chapterPageIndex -> $latest"
            }
        }
    }

    /**
     * Called when the user pressed the back button and is going to leave the reader. Used to
     * trigger deletion of the downloaded chapters.
     */
    fun onActivityFinish() {
        opening.close()
        openingRecoveryJob?.cancel()
        progressDraw?.removeListener()
        progressDraw = null
        renderedProgress.deselect()
        deletePendingChapters()
    }

    /**
     * Whether this presenter is initialized yet.
     */
    fun needsInit(): Boolean = !opening.delivered && !closingReader

    /**
     * Initializes this presenter with the given [mangaId] and [initialChapterId]. This method will
     * fetch the manga from the database and initialize the initial chapter.
     */
    suspend fun init(
        mangaId: Long,
        initialChapterId: Long,
        page: Int?,
        fromKomgaShelf: Boolean = false,
    ): Result<Boolean> = opening.await {
        initializeReader(mangaId, initialChapterId, page, fromKomgaShelf)
    }

    private suspend fun initializeReader(
        mangaId: Long,
        initialChapterId: Long,
        page: Int?,
        fromKomgaShelf: Boolean,
    ): Result<Boolean> {
        return withIOContext {
            eu.kanade.tachiyomi.diagnostic.DiagLog.i(
                "ReaderInit", "init manga=$mangaId chapter=$initialChapterId page=$page",
            )
            try {
                val manga = getManga.await(mangaId)
                if (manga != null) {
                    // SY -->
                    sourceManager.isInitialized.first { it }
                    val source = sourceManager.getOrStub(manga.source)
                    val relativeTime = uiPreferences.relativeTime.get()
                    val autoScrollFreq = readerPreferences.autoscrollInterval.get()
                    // SY <--
                    mutableState.update {
                        it.copy(
                            manga = manga,
                            /* SY --> */
                            dateRelativeTime = relativeTime,
                            ehAutoscrollFreq = if (autoScrollFreq == -1f) {
                                ""
                            } else {
                                autoScrollFreq.toString()
                            },
                            isAutoScrollEnabled = autoScrollFreq != -1f,
                            /* SY <-- */
                        )
                    }
                    if (chapterId == -1L) {
                        chapterId = restoredFrame?.firstOrNull()?.takeUnless { incognitoMode } ?: initialChapterId
                    }

                    val context = Injekt.get<Application>()
                    if (source is KomgaSource && komgaNetworkMonitor == null) {
                        komgaRecovery.updateNetwork(context.komgaReaderRoute())
                        komgaNetworkMonitor = context.komgaReaderRoutes()
                            .onEach(komgaRecovery::updateNetwork)
                            .launchIn(viewModelScope)
                    }
                    // val source = sourceManager.getOrStub(manga.source)
                    loader = ChapterLoader(
                        context = context,
                        downloadManager = downloadManagerHandle,
                        downloadProvider = downloadProvider,
                        manga = manga,
                        source = source, /* SY --> */
                        readerPrefs = readerPreferences,
                        // SY --> Komiho: 非流化缓存进度通道（远程整本下载：PDF / WebDAV 回退）。
                        onCacheProgress = { frac ->
                            _chapterCacheProgress.value = frac
                            _chapterCaching.value = true
                        },
                        komgaNetworkGeneration = { komgaRecovery.generation },
                        komgaPrefetchPaused = readerPrefetchPaused,
                        // SY <--
                    )

                    // Komiho: 续读章节的文件已被删/移走时（本地章节已从列表剔除），退到第一条
                    // 仍存在的章节；否则 first{} 会抛 NoSuchElementException，阅读器直接关掉。
                    val initialChapter = chapterList.firstOrNull { chapterId == it.chapter.id }
                        ?: chapterList.firstOrNull()
                    if (initialChapter == null) {
                        error("没有可读的章节（本地文件可能已被移走）")
                    }
                    if (chapterId != initialChapter.chapter.id) {
                        chapterId = initialChapter.chapter.id!!
                    }
                    val initialLoader = requireNotNull(loader)
                    val requested = restoredPageIndex(restoredFrame, initialChapter.chapter.id, incognitoMode) {
                        if (source is KomgaSource) {
                            ProgressJournal(context).read(initialChapter.chapter.url).openingPosition
                        } else null
                    } ?: page.takeIf { initialChapter.chapter.id == initialChapterId }
                    val refreshUnopened = fromKomgaShelf && restoredFrame == null && initialChapter.chapter.id == initialChapterId
                    try {
                        loadChapter(initialLoader, initialChapter, requested, refreshUnopened = refreshUnopened)
                    } catch (failure: Exception) {
                        // Inconsistent metadata can be retried manually, without the
                        // automatic network retry loop or leaving the current book.
                        if (failure !is KomgaTransportException && failure !is KomgaPageListException) throw failure
                        withUIContext {
                            opening.requireOpen()
                            startKomgaOpeningRecovery(initialLoader, initialChapter, requested, failure, refreshUnopened)
                        }
                    }
                    Result.success(true)
                } else {
                    // Unlikely but okay
                    eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                        "ReaderInit",
                        "manga not found mangaId=$mangaId（init 返回 false，阅读器将关闭 → 退回上一层）",
                    )
                    Result.success(false)
                }
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    throw e
                }
                // SY --> 加密本/加密 PDF 缺密码：暂存待重载章节，交上层弹密码框（不当致命错误）
                if (e is ArchivePasswordException || e is PdfPasswordException) {
                    archivePasswordChapter = chapterList.firstOrNull { chapterId == it.chapter.id }
                    archivePasswordPage = page
                } else {
                    eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                        "ReaderInit",
                        "init 失败 mangaId=$mangaId chapter=$initialChapterId",
                        e,
                    )
                }
                // SY <--
                Result.failure(e)
            }
        }
    }

    private fun startKomgaOpeningRecovery(
        loader: ChapterLoader,
        chapter: ReaderChapter,
        requestedPage: Int?,
        initialFailure: Exception,
        refreshUnopened: Boolean,
    ) {
        val page = (requestedPage ?: chapter.chapter.last_page_read.toInt()).coerceAtLeast(0) + 1
        val firstRequest = openingRetry.value
        _komgaOpeningRecovery.value = KomgaOpeningRecovery(page, busy = false, failure = initialFailure)
        openingRecoveryJob = viewModelScope.launch {
            var lastEpisode = -1L
            var handledRequest = firstRequest
            var failure: Throwable = initialFailure
            while (true) {
                val (episode, request) = combine(komgaRecovery.state, openingRetry, ::Pair).first { (connection, manual) ->
                    val transport = failure as? KomgaTransportException
                    connection.foreground && (
                        manual != handledRequest ||
                            (transport != null && connection.canRetry(transport.networkGeneration, lastEpisode))
                    )
                }
                val manual = request != handledRequest
                handledRequest = request
                lastEpisode = episode.generation
                val waits = if (manual) listOf(0L) else episode.retryDelays((failure as KomgaTransportException).networkGeneration)
                for (wait in waits) {
                    if (wait > 0 && kotlinx.coroutines.withTimeoutOrNull(wait) {
                            combine(komgaRecovery.state, openingRetry, ::Pair).first { (network, retry) ->
                                network != episode || retry != request
                            }
                        } != null
                    ) break
                    if (komgaRecovery.state.value != episode || openingRetry.value != request) break
                    _komgaOpeningRecovery.value = KomgaOpeningRecovery(page, busy = true, failure = null)
                    try {
                        loadChapter(loader, chapter, requestedPage, refreshUnopened = refreshUnopened)
                        _komgaOpeningRecovery.value = null
                        return@launch
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        failure = error
                        _komgaOpeningRecovery.value = KomgaOpeningRecovery(page, busy = false, failure = error)
                        if (error !is KomgaTransportException) break
                    }
                }
            }
        }
    }

    // SY -->
    // Main thread only. Avoid copying a large series on every turn, and keep a freshly
    // checked or drawn page visible when the next full directory request fails.
    private val directoryChanges = mutableMapOf<String, ChapterDirectoryProgress>()

    fun getChapters(): List<ReaderChapterItem> {
        val currentChapter = getCurrentChapter()

        val snapshot = state.value
        return chapterList.map {
            val chapter = it.chapter.toDomainChapter()!!
            val progress = directoryChanges[chapter.url] ?: snapshot.komgaDirectoryProgress[chapter.url]
            val total = it.pages?.size ?: progress?.pageCount?.takeIf { count -> count > 0 }
                ?: ChapterPageCountMemo.get(chapter.url).takeIf { count -> count > 0 } ?: chapter.totalPages
            val read = progress?.position?.completed ?: chapter.read
            ReaderChapterItem(
                chapter = chapter.copy(read = read),
                manga = manga!!,
                isCurrent = it.chapter.id == currentChapter?.chapter?.id,
                visiblePage = chapterProgressPage(
                    snapshot.bookmarkPage?.takeIf { page -> page.chapterId == chapter.id }?.index?.plus(1),
                    progress?.position?.page, chapter.lastPageRead, read, total,
                ),
                pageCount = total,
                dateFormat = UiPreferences.dateFormat(uiPreferences.dateFormat.get()),
            )
        }
    }
    // SY <--

    /**
     * Loads the given [chapter] with this [loader] and updates the currently active chapters.
     * Callers must handle errors.
     */
    private suspend fun loadChapter(
        loader: ChapterLoader,
        chapter: ReaderChapter,
        // SY -->
        page: Int? = null,
        fromDirectory: Boolean = false,
        refreshUnopened: Boolean = fromDirectory,
        // SY <--
    ): ViewerChapters = withUIContext {
        opening.withChapter(chapter) {
            withIOContext { loadAndInstallChapter(loader, chapter, page, fromDirectory, refreshUnopened) }
        }
    }

    private suspend fun loadAndInstallChapter(
        loader: ChapterLoader,
        chapter: ReaderChapter,
        page: Int?,
        fromDirectory: Boolean,
        refreshUnopened: Boolean,
    ): ViewerChapters {
        // SY --> Komiho: 每次加载章节先复位缓存进度（0f = 转圈；有整本下载时由加载器逐步上报）。
        _chapterCacheProgress.value = 0f
        _chapterCaching.value = false
        // 普通打开窗口开始：首图解码 / 图像增强期间显示纯文字提示，绘制完成后置 false。
        _chapterOpening.value = true
        _openingChapterId = chapter.chapter.id
        // SY <--
        val owner = manga
        var verifiedPosition: Position? = null
        var verifiedCount = 0
        var directoryHalf: String? = null
        if (owner?.source == KomgaSource.ID) {
            val key = chapter.chapter.url
            val preloaded = chapter.state is ReaderChapter.State.Loaded
            var verifiedFile: KomgaFileVersion? = null
            val fresh = coroutineScope {
                val pending = if (refreshUnopened && !incognitoMode && isKomgaNetworkConnected) {
                    async(Dispatchers.IO) {
                        val context = Injekt.get<Application>()
                        ProgressJournal(context).unopenedDirectoryPosition(
                            key, owner.url, chapter.chapter.read || chapter.chapter.last_page_read > 0,
                            onVerifiedBook = {
                                verifiedCount = it.media.pagesCount
                                verifiedFile = KomgaFileVersion.from(it)
                            },
                        ) { KomgaSource(context).forUrlOrNull(key)?.apiClient() }
                    }
                } else null
                // Enter Loading on the same dispatcher as preloadNeighbor.
                withUIContext {
                    chapter.loadKomgaPages {
                        loader.loadChapter(chapter, page, deferKomgaSelection = refreshUnopened)
                    }
                }
                pending?.await()
            }
            if (fromDirectory || fresh != null) {
                verifiedPosition = fresh
                if (verifiedCount <= 0) {
                    verifiedCount = state.value.komgaDirectoryProgress[key]?.pageCount?.takeIf { it > 0 }
                        ?: KomgaNameCache.pageCount(chapter.chapter.memo)
                }
                (chapter.pageLoader as? KomgaPageLoader)?.reconcilePageCount(verifiedCount, preloaded, verifiedFile)
                val context = Injekt.get<Application>()
                directoryHalf = chapter.resumeFromDirectory(
                    incognitoMode, fresh ?: state.value.komgaDirectoryProgress[key]?.position,
                    readHalf = { id -> if (fromDirectory) KomgaSplitResume.read(context, id) else null },
                ) { ProgressJournal(context).read(it) }
            }
            // Resolve the actual starting page before queuing any image or its neighbors.
            if (refreshUnopened) (chapter.pageLoader as? KomgaPageLoader)?.select(chapter.requestedPage)
        } else {
            loader.loadChapter(chapter, page)
        }
        // Komiho: 换章后重置「会话起始页」——每一章都重新判断用户是否已开始阅读。
        sessionStartPage = -1
        // SY --> Komiho: 整本下载已在 loader.loadChapter 内完成，其后只剩页面解码，不再属于「缓存中」。
        _chapterCaching.value = false
        // SY <--
        // Komiho (2026-11-06): 记录总页数 —— 文件浏览器要显示「62/166」的分母。
        //
        // Komiho (2026-11-07): 不再要求 `contentKey != null`。SMB 的目录列表拿不到
        // size/mtime 时整个目录的章节 key 都是 null（实测 22 卷只有被点开那卷有 key），
        // 那样除第一卷外都写不进总页数，文件浏览器就永远只有第一卷有进度。
        // 总页数只按「是不是文件型章节」判断，而 updateChapterTotalPages 只改
        // total_pages、不动 last_modified_at，所以原来担心的「无谓刷新同步判定」并不存在。
        val knownPages = chapter.pages?.size ?: 0
        val chapterId = chapter.chapter.id
        // 文件型章节 = 本地路径 / webdav: / smb://；网络漫画章节是 http。
        // Komga 章节用的是内部 scheme `komga://book/{id}`（不是 http），光判 http 会把它
        // 也算成文件章节，给网络章节写 total_pages —— 去掉 contentKey 门槛后才会暴露。
        val chapterUrl = chapter.chapter.url
        val isFileChapter = !chapterUrl.startsWith("http") &&
            !chapterUrl.startsWith("komga://")
        var storedChapter: tachiyomi.domain.chapter.model.Chapter? = null
        if (isFileChapter && chapterId != null) {
            val chapterRepo = Injekt.get<tachiyomi.domain.chapter.repository.ChapterRepository>()
            storedChapter = runCatching { chapterRepo.getChapterById(chapterId) }.getOrNull()
            if (knownPages > 0 && storedChapter != null && storedChapter.totalPages != knownPages) {
                runCatching { chapterRepo.updateChapterTotalPages(chapterId, knownPages) }
            }
        }
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            "FileProgress",
            "pages file=$isFileChapter id=$chapterId n=$knownPages " +
                "key=${storedChapter?.contentKey} total=${storedChapter?.totalPages}",
        )

        val currentId = chapter.chapter.id!!
        withIOContext { downloadManagerHandle.prepareReaderQueue(Injekt.get<Application>(), currentId) }
        val newChapters = withUIContext {
            opening.requireOpen()
            // A complete Komga directory can replace the shorter cache during queue preparation.
            // Resolve both neighbors from the same snapshot used when installing the viewer.
            val directory = onlineChapters?.includingOpenBook(chapterList, chapter) { it.chapter.id }
                ?.also { expandedChapters = it } ?: chapterList
            val chapterPos = directory.indexOf(chapter)
            val installed = ViewerChapters(
                chapter,
                directory.getOrNull(chapterPos - 1),
                if (chapterPos >= 0) directory.getOrNull(chapterPos + 1) else null,
            )
            chapterToDownload = downloadManagerHandle.cancelForReader(currentId)
            directoryOpen = if (fromDirectory) KomgaDirectoryOpen(chapter, directoryHalf) else null
            verifiedPosition?.let { directoryChanges[chapterUrl] = ChapterDirectoryProgress(it, verifiedCount) }
            mutableState.installViewer(installed)
            installed
        }
        // SY --> Komiho: 触发条件「章节打开时」——WebDAV / SMB / 115（其进度才进同步备份）。
        val openUrl = chapter.chapter.url
        if (KomihoSync.syncableSourceUrl(openUrl)) {
            runCatching { KomihoSync.autoSync(Injekt.get<Application>(), KomihoSync.TRIGGER_CHAPTER_OPEN) }
        }
        // SY <--
        return newChapters
    }

    /**
     * Called when the user changed to the given [chapter] when changing pages from the viewer.
     * It's used only to set this chapter as active.
     */
    private fun loadNewChapter(chapter: ReaderChapter) {
        val loader = loader ?: return

        viewModelScope.launch {
            chapterSwitch.withLock {
                val current = state.value.viewerChapters ?: return@launch
                if (chapter !== current.prevChapter && chapter !== current.nextChapter) return@launch
                activateChapter(loader, chapter)
            }
        }
    }

    private suspend fun activateChapter(loader: ChapterLoader, chapter: ReaderChapter) {
        withIOContext {
            logcat { "Loading chapter" }

            syncReadingProgress()

            try {
                loadChapter(loader, chapter)
            } catch (e: Throwable) {
                if (e is CancellationException) {
                    throw e
                }
                // Komiho: 章节打开失败要进导出日志 —— logcat 只在现场，用户导出的诊断日志里没有。
                eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                    "ReaderLoad",
                    "打开章节失败 error=${e.javaClass.simpleName}",
                )
            }
        }
    }

    private var directoryOpen: KomgaDirectoryOpen? = null

    internal fun consumeDirectoryOpen(chapter: ReaderChapter): Boolean =
        chapter === getCurrentChapter() && directoryOpen?.consume(chapter) == true

    fun loadNewChapterFromDialog(chapter: Chapter) {
        viewModelScope.launch {
            val newChapter = chapterList.firstOrNull { it.chapter.id == chapter.id } ?: return@launch
            if (newChapter === getCurrentChapter()) return@launch
            loadAdjacent(newChapter, fromDirectory = manga?.source == KomgaSource.ID)
        }
    }

    /**
     * Called when the user is going to load the prev/next chapter through the toolbar buttons.
     */
    private suspend fun loadAdjacent(chapter: ReaderChapter, fromDirectory: Boolean = false): ReaderChapter? =
        chapterSwitch.withLock {
            if (chapter === getCurrentChapter() || chapterList.none { it === chapter }) return@withLock null
            loadAdjacentLocked(chapter, fromDirectory)
        }

    private suspend fun loadAdjacentLocked(chapter: ReaderChapter, fromDirectory: Boolean): ReaderChapter? {
        val loader = loader ?: return null

        logcat { "Loading adjacent chapter" }

        // A second directory switch can arrive before the previous target drew and flushed the old half.
        if (fromDirectory) splitResume.flush()
        mutableState.update { it.copy(isLoadingAdjacentChapter = true) }
        try {
            return withIOContext { loadChapter(loader, chapter, fromDirectory = fromDirectory).currChapter }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            // Komiho: 上一卷/下一卷切换失败（续卷最常见的失败点）要进导出日志。
            eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                "ReaderAdjacent",
                "切换相邻章节失败 error=${e.javaClass.simpleName}",
            )
            // Komiho: 失败原因是「本地文件已被删除/移走」时，不把用户钉在报错页 ——
            // 沿同一方向继续找第一个仍存在的章节并打开（列表是打开阅读器时的快照，
            // 阅读期间被删的章节仍在里面）。
            return openNextExistingLocalChapter(loader, chapter)
        } finally {
            if (_openingChapterId != getCurrentChapter()?.chapter?.id) {
                _chapterOpening.value = false
                _openingChapterId = null
                _chapterCaching.value = false
            }
            mutableState.update { it.copy(isLoadingAdjacentChapter = false) }
        }
    }

    /**
     * Komiho: [failed] 确认已从磁盘消失时，沿原方向（下一章 / 上一章）跳到第一个仍存在的
     * 章节并打开。返回实际打开的章节。
     *
     * 只在「确认不存在」时生效：判不了的情况按原来的失败处理，避免把权限问题、损坏文件
     * 误当成「这章没了」静默跳过。
     */
    private suspend fun openNextExistingLocalChapter(loader: ChapterLoader, failed: ReaderChapter): ReaderChapter? {
        val existing = localExistingChapterUrls(manga ?: return null) ?: return null
        if (chapterExistsLocally(failed.chapter.url, existing)) return null
        val failedIndex = chapterList.indexOf(failed)
        if (failedIndex < 0) return null
        val currentIndex = getCurrentChapter()?.let { chapterList.indexOf(it) } ?: -1
        val step = if (failedIndex > currentIndex) 1 else -1
        var i = failedIndex + step
        while (i in chapterList.indices) {
            val candidate = chapterList[i]
            if (chapterExistsLocally(candidate.chapter.url, existing)) {
                return try {
                    withIOContext { loadChapter(loader, candidate) }
                    logcat { "跳过已删除的本地章节" }
                    candidate
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                        "ReaderAdjacent",
                        "跳过缺失章节后仍失败 error=${e.javaClass.simpleName}",
                    )
                    null
                }
            }
            i += step
        }
        return null
    }

    /**
     * Called when the viewers decide it's a good time to preload a [chapter] and improve the UX so
     * that the user doesn't have to wait too long to continue reading.
     */
    suspend fun preload(chapter: ReaderChapter) {
        if (chapter.state is ReaderChapter.State.Loaded || chapter.state == ReaderChapter.State.Loading) {
            return
        }

        val komga = manga?.source == KomgaSource.ID
        if (!komga && chapter.pageLoader?.isLocal == false) {
            val manga = manga ?: return
            val dbChapter = chapter.chapter
            val isDownloaded = downloadCache.isChapterDownloaded(
                dbChapter.name,
                dbChapter.scanlator,
                dbChapter.url,
                /* SY --> */ manga.ogTitle /* SY <-- */,
                manga.source,
                skipCache = true,
            )
            if (isDownloaded) {
                chapter.state = ReaderChapter.State.Wait
            }
        }

        if (chapter.state != ReaderChapter.State.Wait && chapter.state !is ReaderChapter.State.Error) {
            return
        }

        val loader = loader ?: return
        try {
            logcat { "Preloading chapter" }
            if (komga) {
                withUIContext {
                    if (!closingReader) state.value.viewerChapters.preloadNeighbor(chapter) {
                        loader.loadChapter(chapter, preloading = true)
                    }
                }
            } else {
                loader.loadChapter(chapter)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) {
                throw e
            }
            // Komiho: 预载（翻到卷末自动续卷走的就是这里）此前完全静默 —— 失败后界面只是停在
            // 过渡页/报错页，导出的诊断日志里一个字都没有，无法判断是文件缺失还是连接断开。
            eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                "ReaderPreload",
                "预载章节失败 error=${e.javaClass.simpleName}",
            )
            return
        }
        if (!komga || chapter.state is ReaderChapter.State.Loaded) {
            eventChannel.trySend(Event.ReloadViewerChapters)
        }
    }

    fun onViewerLoaded(viewer: Viewer?) {
        (viewer as? PagerViewer)?.setPrefetchPaused(readerPrefetchPaused.value)
        mutableState.update {
            it.copy(viewer = viewer)
        }
    }

    fun clearViewerReference(viewer: Viewer?) {
        if (viewer == null || state.value.viewer === viewer) {
            progressDraw?.removeListener()
            progressDraw = null
            waitingForDraw = null
            renderedProgress.deselect()
        }
        mutableState.update { state ->
            if (viewer == null || state.viewer === viewer) state.copy(viewer = null) else state
        }
    }

    /**
     * Called every time a page changes on the reader. Used to mark the flag of chapters being
     * read, update tracking services, enqueue downloaded chapter deletion, and updating the active chapter if this
     * [page]'s chapter is different from the currently active.
     */
    fun onPageSelected(
        page: ReaderPage,
        extraPage: ReaderPage? = null,
    ) {
        // Backtracking can land on the second half before the first half is visible.
        if (page is InsertPage) {
            refreshVisibleKomgaPages(page, null)
            return
        }

        // SY -->
        // Komiho: 记录本次会话的起始页（只在第一次上报时写），供「远端进度跟随」判断用户是否已开始阅读。
        if (sessionStartPage < 0) sessionStartPage = page.index
        // SY <--

        val selectedChapter = page.chapter
        val pages = selectedChapter.pages ?: return

        // MihonSY: auto-detect webtoons by image aspect ratio (webtoons are tall strips)
        maybeAutoWebtoonByAspectRatio(page)

        // Save last page read and mark as read if needed
        refreshVisibleKomgaPages(page, extraPage)

        if (selectedChapter != getCurrentChapter()) {
            logcat { "Setting active chapter" }
            loadNewChapter(selectedChapter)
        }

        val inDownloadRange = page.number.toDouble() / pages.size > 0.25
        if (inDownloadRange) {
            downloadNextChapters()
        }

        eventChannel.trySend(Event.PageChanged)
    }

    // MihonSY -->
    /** Set once the aspect-ratio check has finished (either switched or gave up). */
    @Volatile
    private var autoWebtoonAspectDone = false

    /**
     * MihonSY: 比例检测命中的章节 URL——自动条漫只对「这一章」内存生效，
     * 绝不写入 manga.readingMode（持久记忆只由用户手动切换模式更新）。
     * 换章后本章标记失效；新章仍会重新检测，但本书若已被判为条漫则直接继承
     * （见 [autoWebtoonMangaId]），同系列混排条漫/页漫仍可按章复核退回。
     */
    @Volatile
    private var autoWebtoonEffectiveChapter: String? = null

    /**
     * Komiho:「这本书是条漫」的**会话内**记忆（不写 manga.readingMode）。
     *
     * 任意一章被比例探测命中后记下本书 id，之后**其余章节直接按条漫解析**
     * （见 [getMangaReadingMode]）—— 不再逐章重判，也就不再每章翻转一次 viewer
     * 并顺带弹一次模式提示。复核仍保留：新章开头几页全部量完且都不是长条时撤销这条记忆、
     * 退回页漫（见 [revertAutoWebtoonMangaMemoryIfNeeded]），混排系列不会被粘死。
     */
    @Volatile
    private var autoWebtoonMangaId: Long? = null

    /** Chapter URL the current check session belongs to; reset on chapter change. */
    private var autoWebtoonCheckChapter: String? = null

    /** Indices (0-based) of early pages in the current chapter already measured as non-tall. */
    private val autoWebtoonCheckedIndices: MutableSet<Int> = Collections.synchronizedSet(HashSet())

    /**
     * How many delayed re-checks remain for the current chapter. Each re-check
     * gives still-downloading early pages a chance to be measured so the switch
     * happens without requiring the user to scroll first.
     */
    private var autoWebtoonRetriesLeft = 0

    /**
     * Heuristic auto-webtoon by image aspect ratio.
     *
     * Webtoon chapters are (almost) always long strips, but a chapter may open with a cover
     * page (normal manga ratio ~1.5) before the long strips start. Instead of inspecting only
     * the first page, we inspect the first [AUTO_WEBTOON_PAGES_TO_CHECK] pages as the reader
     * passes through them: if ANY of them is a tall strip (ratio above
     * [AUTO_WEBTOON_MIN_ASPECT_RATIO]) the chapter is a webtoon and the reader switches to
     * webtoon mode (in-memory; the saved manga mode is never touched). 命中后同时记下
     * 「这本书是条漫」（[autoWebtoonMangaId]），本书其余章节直接按条漫起、免逐章翻转。
     * Only when all of them turn out normal-sized does the check give up（那时若本条记忆存在会撤销）。
     *
     * Triggered from TWO places (MihonSY):
     *  1. [onPageSelected] — fallback, fires on page turns.
     *  2. [ReaderActivity.onPageLoaded] — a page's image finished decoding, so the
     *     aspect-ratio check runs the moment a strip is Ready, without waiting for the
     *     user to scroll to it.
     *
     * Complements the tag/source based detection in [getMangaReadingMode].
     */
    internal fun maybeAutoWebtoonByAspectRatio(page: ReaderPage) {
        if (autoWebtoonAspectDone) return
        if (!readerPreferences.useAutoWebtoon.get()) return
        val manga = manga ?: return
        // Only when the manga has no explicit reading mode (still DEFAULT).
        // MihonSY: 非 DEFAULT 只剩用户手动记忆——手动选择优先，自动检测永不覆盖。
        if (effectiveReaderFlag(bookFlags(page.chapter)?.get() ?: 0, ReadingMode.MASK, manga.readingMode.toInt()) != 0) return
        // MihonSY: 只检测当前激活章节——预加载章的就绪页面不触发，
        // 避免读到上一章时被下一章的预载结果提前重建 viewer。
        if (page.chapter != getCurrentChapter()) return
        // Skip if tag/source based detection already resolved to webtoon
        // Komiho: 「本书是条漫」的会话记忆**不**在此跳过 —— 继承来的章节仍要复核，
        // 量完发现开头几页都不是长条就撤销记忆退回页漫（见本函数里 conclude 的调用处）。
        if (isWebtoonByTagOrDefault(manga)) return

        val chapterPages = page.chapter.pages ?: return
        val checkCount = minOf(AUTO_WEBTOON_PAGES_TO_CHECK, chapterPages.size)

        // A new chapter starts a fresh check window.
        val chapterUrl = page.chapter.chapter.url
        if (autoWebtoonCheckChapter != chapterUrl) {
            synchronized(autoWebtoonCheckedIndices) { autoWebtoonCheckedIndices.clear() }
            autoWebtoonCheckChapter = chapterUrl
            // Fresh window: allow a few delayed re-checks for still-loading pages.
            autoWebtoonRetriesLeft = AUTO_WEBTOON_RETRIES
            // MihonSY: 检测窗口按章独立——新章重开窗口（旧实现 done 后永不复位，
            // 同一会话里第一章放弃检测后，后续条漫章节永远不再判断）。
            autoWebtoonAspectDone = false
            // MihonSY: 上一章的自动条漫只对上一章生效——进入新章时若解析出的
            // 模式不同（如条漫章 → 页漫章），立即按新章模式重建 viewer。
            val previousMode = getMangaReadingMode()
            if (autoWebtoonEffectiveChapter != null && autoWebtoonEffectiveChapter != chapterUrl) {
                autoWebtoonEffectiveChapter = null
                if (getMangaReadingMode() != previousMode) {
                    logcat { "MihonSY auto-webtoon: leaving auto-webtoon chapter, rebuilding viewer for new chapter" }
                    recreateViewerForAutoMode()
                }
            }
        }

        // Check EVERY early page that is already ready, not just the current one.
        // A webtoon may open with a horizontal cover before the tall strips start;
        // measuring only the cover would defer the switch until the user scrolls.
        // Pages still queued/downloading are skipped here - they will be picked up
        // when they become ready and onPageSelected fires again.
        val readyPages = chapterPages
            .take(checkCount)
            .filter { it.status == Page.State.Ready && it.stream != null }
        if (readyPages.isEmpty()) return

        viewModelScope.launchIO {
            val hit = probeAutoWebtoonPages(readyPages)
            if (hit != null) {
                logcat { "MihonSY auto-webtoon: page ${hit.number} is a tall strip, switching to webtoon mode" }
                applyAutoWebtoonForCurrentChapter(chapterUrl)
                return@launchIO
            }
            if (concludeAutoWebtoonCheckIfAllEarlyChecked(checkCount)) {
                // Komiho: 复核不过 ⇒ 撤销「本书是条漫」的会话记忆并退回页漫（混排系列）。
                revertAutoWebtoonMangaMemoryIfNeeded()
                return@launchIO
            }
            if (autoWebtoonRetriesLeft > 0) {
                // Some early pages are still downloading. Retry shortly so a strip that
                // becomes ready after the cover (without the user scrolling) is still
                // detected and the reader switches to webtoon mode immediately.
                autoWebtoonRetriesLeft--
                viewModelScope.launchIO {
                    delay(700)
                    if (!autoWebtoonAspectDone) {
                        val firstPage = page.chapter.pages?.firstOrNull() ?: return@launchIO
                        maybeAutoWebtoonByAspectRatio(firstPage)
                    }
                }
            }
        }
    }

    /**
     * Komiho (2026-09-24): 首次把章节喂给 viewer **之前**的提前判定。
     *
     * 本地目录 / 归档 / SMB·WebDAV 散图源在列页时（`PageLoader.getPages()`）就把所有页置
     * `Page.State.Ready`，而判定只需读图片头（[measurePageAspectRatio] 走 ImageUtil 只读宽高，
     * 不解像素；系统 bounds 读不出时由 JNI 解析容器头兜底），
     * 所以模式可以在 viewer 拿到第一页之前就定下来 —— 避免「先按页漫建起来、再切换重建」，
     * 那条路径会把可见页白白解码一遍。
     *
     * 只探测**已经 Ready** 的页面，绝不等待：在线源的页面 Ready 由 holder 拉取驱动，不喂章节就没人
     * 下载，在这里等会死锁；所以没有 Ready 页时立即返回。探测有 [PRE_RESOLVE_BUDGET_MS] 预算，
     * 超预算就把剩下的交给兜底路径（[maybeAutoWebtoonByAspectRatio]），不拖首屏。
     *
     * @return true 表示模式已改，调用方应**先重建 viewer 再喂章节**（此刻 viewer 手里一页都没有，
     *         重建是零成本的）。
     */
    internal suspend fun preResolveAutoWebtoon(chapter: ReaderChapter): Boolean {
        if (!readerPreferences.useAutoWebtoon.get()) return false
        val manga = manga ?: return false
        // 只对「没有显式模式」的书生效：手动选择的模式优先，自动检测永不覆盖。
        if (effectiveReaderFlag(bookFlags(chapter)?.get() ?: 0, ReadingMode.MASK, manga.readingMode.toInt()) != 0) return false
        // 标签/来源推断、或全局默认就是条漫（Komga 的 readingDirection、tags 里的 webtoon/long strip）
        // ⇒ 无需再探，也不该被复核撤销。
        if (isWebtoonByTagOrDefault(manga)) return false
        // 本章的探测已经命中过 ⇒ 已定案。
        if (autoWebtoonEffectiveChapter == chapter.chapter.url) return false
        val chapterPages = chapter.pages ?: return false
        val chapterUrl = chapter.chapter.url
        if (autoWebtoonCheckChapter != chapterUrl) {
            // 新章：重开检测窗口。与 [maybeAutoWebtoonByAspectRatio] 里的窗口重开口径一致，
            // 但不重复「离开条漫章就重建」那一步 —— 新章 URL 与旧 effectiveChapter 不同，
            // getMangaReadingMode() 本就已经回落到默认，那一步不会生效。
            synchronized(autoWebtoonCheckedIndices) { autoWebtoonCheckedIndices.clear() }
            autoWebtoonCheckChapter = chapterUrl
            autoWebtoonRetriesLeft = AUTO_WEBTOON_RETRIES
            autoWebtoonAspectDone = false
        } else if (autoWebtoonAspectDone) {
            return false
        }

        val checkCount = minOf(AUTO_WEBTOON_PAGES_TO_CHECK, chapterPages.size)
        val readyPages = chapterPages
            .take(checkCount)
            .filter { it.status == Page.State.Ready && it.stream != null }
        if (readyPages.isEmpty()) return false

        return withIOContext {
            val hit = probeAutoWebtoonPages(
                readyPages = readyPages,
                deadlineMillis = System.currentTimeMillis() + PRE_RESOLVE_BUDGET_MS,
            )
            if (hit != null) {
                // Komiho 诊断：这条决策要能在 logcat 里看见（logcat{} 走 XLog，不进 logcat），
                // 否则排查「第一帧用了哪种 viewer」时只能靠猜。
                eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                    KOMIHA_AUTOWEBTOON_TAG,
                    "pre-resolve: page ${hit.number} is a tall strip -> webtoon before first feed",
                )
                logcat {
                    "MihonSY auto-webtoon: page ${hit.number} is a tall strip, " +
                        "switching to webtoon mode (before first feed)"
                }
                markAutoWebtoonForChapter(chapterUrl)
            } else if (concludeAutoWebtoonCheckIfAllEarlyChecked(checkCount)) {
                eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                    KOMIHA_AUTOWEBTOON_TAG,
                    "pre-resolve: none of the first $checkCount pages is tall -> keep page mode",
                )
                // Komiho: 头几页都不是长条 ⇒ 撤销「本书是条漫」的记忆；若模式因此变了，
                // 返回 true 让调用方**在喂章节前**重建（此刻 viewer 手里还没有页，重建零成本）。
                revertAutoWebtoonMangaMemoryIfNeeded(rebuild = false)
            } else {
                // 判定不了（预算用尽 / 早期页还没量完）：保留「本书是条漫」的记忆即可，无需重建。
                false
            }
        }
    }

    /**
     * Komiho: 逐个探测 [readyPages] 的图片比例（只读图片头，不解码像素）。命中长条返回那一页；
     * 未命中的页记入 [autoWebtoonCheckedIndices]，已量过的页跳过。
     *
     * [deadlineMillis] 给「首次喂章节前」的判定设预算：超预算立刻返回 null，剩下的交给兜底路径。
     * 必须在 IO 上下文调用（会读磁盘 / 网络）。
     */
    private fun probeAutoWebtoonPages(
        readyPages: List<ReaderPage>,
        deadlineMillis: Long = Long.MAX_VALUE,
    ): ReaderPage? {
        for (candidate in readyPages) {
            if (System.currentTimeMillis() > deadlineMillis) return null
            if (synchronized(autoWebtoonCheckedIndices) { autoWebtoonCheckedIndices.contains(candidate.index) }) {
                continue
            }
            val ratio = measurePageAspectRatio(candidate) ?: continue
            logcat { "MihonSY auto-webtoon aspect check page ${candidate.number}: ratio=$ratio" }
            if (ratio > AUTO_WEBTOON_MIN_ASPECT_RATIO) return candidate
            synchronized(autoWebtoonCheckedIndices) { autoWebtoonCheckedIndices.add(candidate.index) }
        }
        return null
    }

    /** 早期页全部量过且都不是长条 ⇒ 本章判定结束（放弃自动条漫）。返回是否就此结束。 */
    private fun concludeAutoWebtoonCheckIfAllEarlyChecked(checkCount: Int): Boolean {
        val allEarlyChecked = synchronized(autoWebtoonCheckedIndices) {
            (0 until checkCount).all { autoWebtoonCheckedIndices.contains(it) }
        }
        if (allEarlyChecked) {
            autoWebtoonAspectDone = true
            logcat { "MihonSY auto-webtoon: none of the first $checkCount pages is tall, giving up" }
        }
        return allEarlyChecked
    }

    /**
     * 把 [chapterUrl] 记为「本章自动条漫」，并把本书记为「会话内条漫」（[autoWebtoonMangaId]，
     * 后续章节免重判），返回**模式是否真的变了**（调用方据此决定是否重建 viewer）。
     * 只改内存状态，不写 manga.readingMode。
     */
    private fun markAutoWebtoonForChapter(chapterUrl: String): Boolean {
        val previousMode = getMangaReadingMode()
        autoWebtoonAspectDone = true
        autoWebtoonEffectiveChapter = chapterUrl
        // Komiho: 探测命中 ⇒ 按书记下「这本书是条漫」（会话内），后续章节直接按条漫起。
        autoWebtoonMangaId = manga?.id
        // 已经是条漫（全局默认 / 标签推断 / 本书记忆）时只是记账，模式不变 ⇒ 不需要重建
        return getMangaReadingMode() != previousMode
    }

    /**
     * Komiho: 与「自动条漫」两根内存标记**无关**的判定是否已经给出条漫 ——
     * 全局默认阅读模式就是条漫，或标签/来源推断（`defaultReaderType`）指向条漫。
     *
     * 这类书不需要再做比例探测，也不该被复核撤销（复核只服务于自动探测出来的结果）。
     */
    private fun isWebtoonByTagOrDefault(manga: Manga): Boolean {
        if (readerPreferences.defaultReadingMode.get() == ReadingMode.WEBTOON.flagValue) return true
        val type = manga.mangaType(sourceName = sourceManager.get(manga.source)?.name)
        return manga.defaultReaderType(type) == ReadingMode.WEBTOON.flagValue
    }

    /**
     * Komiho: 复核不过 —— 本章开头几页全部量完且都不是长条 ⇒ 撤销「本书是条漫」的会话记忆，
     * 退回标签/默认推断的模式（混排系列：条漫章后面跟着页漫章）。
     *
     * [rebuild] = true 时自己发重建事件（喂章节**之后**才得出结论的那条路）；
     * = false 时只改状态并返回「模式是否变化」，由 [preResolveAutoWebtoon] 在喂章节前重建。
     */
    private fun revertAutoWebtoonMangaMemoryIfNeeded(rebuild: Boolean = true): Boolean {
        val mangaId = manga?.id ?: return false
        if (autoWebtoonMangaId != mangaId) return false
        val previousMode = getMangaReadingMode()
        autoWebtoonMangaId = null
        autoWebtoonEffectiveChapter = null
        val changed = getMangaReadingMode() != previousMode
        if (!changed) return false
        logcat { "MihonSY auto-webtoon: book-level memory revoked, back to page mode" }
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            KOMIHA_AUTOWEBTOON_TAG,
            "revert: book-level memory revoked (early pages are not tall)",
        )
        if (rebuild) recreateViewerForAutoMode()
        return true
    }

    /**
     * MihonSY: 比例检测命中后调用——把当前章标记为「自动条漫」并按需重建 viewer。
     * 只改内存状态（[autoWebtoonEffectiveChapter]），不写 manga.readingMode：
     * 持久模式记忆仅由用户手动切换（[setMangaReadingMode]）更新，自动判断永不污染。
     *
     * Komiho: 记账交给 [markAutoWebtoonForChapter]；这里额外负责重建 viewer。
     * （[preResolveAutoWebtoon] 走另一条路：它在喂章节前就知道模式，由调用方直接重建，不发事件。）
     */
    private fun applyAutoWebtoonForCurrentChapter(chapterUrl: String) {
        val previousMode = getMangaReadingMode()
        if (!markAutoWebtoonForChapter(chapterUrl)) return
        logcat { "MihonSY auto-webtoon: chapter switches to webtoon (in-memory, not saved)" }
        // Komiho 诊断：这条切换会让 Activity 重建 viewer ⇒ 所有可见页重新解码 + 增强。
        // 上面那句 logcat{} 走 XLog，不进 logcat，所以这里补一条 android.util.Log。
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            KOMIHA_AUTOWEBTOON_TAG,
            "auto-webtoon switch mode=$previousMode->${getMangaReadingMode()} " +
                "(viewer will be recreated)",
        )
        recreateViewerForAutoMode()
    }

    /**
     * MihonSY: 不落库地按 [getMangaReadingMode] 重建 viewer（自动模式切换专用）。
     * 与 [setMangaReadingMode] 相同的位置保存逻辑，但不写数据库、不发 ReloadViewerChapters
     * （状态未变，直接发 RecreateViewer 让 ReaderActivity 重建并重喂章节）。
     */
    private fun recreateViewerForAutoMode() {
        val currChapters = state.value.viewerChapters ?: return
        val currChapter = currChapters.currChapter
        // MihonSY: 不重置 requestedPage——它随翻页/onPageSelected 实时维护（loadChapter 也会按
        // intent page 设好）。旧实现这里强制回退到 last_page_read，会把「从书签跳页/刚进入时」
        // 的位置冲掉，自动条漫判定一命中就跳回第一页或上次阅读页。
        // Komiho 诊断：viewer 重建 = 可见页全部重算（增强不留缓存），值得在日志里留痕。
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            KOMIHA_AUTOWEBTOON_TAG,
            "recreateViewerForAutoMode: sending Event.RecreateViewer " +
                "(requestedPage=${currChapter.requestedPage})",
        )
        // Channel 默认 RENDEZVOUS，trySend 在无接收者时会丢——用 send 保证送达
        viewModelScope.launchIO { eventChannel.send(Event.RecreateViewer) }
    }

    /**
     * Reads the intrinsic width/height of [page]'s image (without decoding pixels)
     * and returns height/width, or null when the image cannot be read.
     */
    private fun measurePageAspectRatio(page: ReaderPage): Float? {
        return try {
            // Komiho: 尺寸读取统一走 ImageUtil —— 系统 bounds 读不出（AVIF 在部分机型恒 0×0）
            // 时自动改用 JNI 解析容器头，仍然不解像素。
            val (width, height) = ImageUtil.readImageSize { page.stream?.invoke() } ?: return null
            height.toFloat() / width
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { "Auto-webtoon aspect check failed error=${e.javaClass.simpleName}" }
            null
        }
    }

    private companion object {
        /** Height/width ratio above which a page is considered a webtoon strip. */
        const val AUTO_WEBTOON_MIN_ASPECT_RATIO = 2.5f

        /**
         * Number of leading pages inspected before giving up. Cover pages (normal ratio)
         * are skipped implicitly: a webtoon whose strips start after the cover is still
         * detected as long as any of the first few pages is a tall strip.
         */
        const val AUTO_WEBTOON_PAGES_TO_CHECK = 5

        /** Max delayed re-checks while waiting for early pages to finish downloading. */
        const val AUTO_WEBTOON_RETRIES = 4

        /**
         * Komiho: [preResolveAutoWebtoon] 的探测预算（ms）。超预算就不再继续量，
         * 剩下的交给 [maybeAutoWebtoonByAspectRatio] 兜底 —— 首屏不等慢源。
         */
        const val PRE_RESOLVE_BUDGET_MS = 150L
    }
    // MihonSY <--

    private fun downloadNextChapters() {
        if (downloadAheadAmount == 0) return
        val manga = manga ?: return

        // Only download ahead if current + next chapter is already downloaded too to avoid jank
        if (getCurrentChapter()?.pageLoader !is DownloadPageLoader) return
        val nextChapter = state.value.viewerChapters?.nextChapter?.chapter ?: return

        viewModelScope.launchIO {
            val isNextChapterDownloaded = downloadManager.isChapterDownloaded(
                nextChapter.name,
                nextChapter.scanlator,
                nextChapter.url,
                // SY -->
                manga.ogTitle,
                // SY <--
                manga.source,
            )
            if (!isNextChapterDownloaded) return@launchIO

            val chaptersToDownload = getNextChapters.await(manga.id, nextChapter.id!!).run {
                if (readerPreferences.skipDupe.get()) {
                    removeDuplicates(nextChapter.toDomainChapter()!!)
                } else {
                    this
                }
            }.take(downloadAheadAmount)

            downloadManager.downloadChapters(
                manga,
                chaptersToDownload,
            )
        }
    }

    /**
     * Determines if deleting option is enabled and nth to last chapter actually exists.
     * If both conditions are satisfied enqueues chapter for delete
     * @param currentChapter current chapter, which is going to be marked as read.
     */
    private fun deleteChapterIfNeeded(currentChapter: ReaderChapter) {
        val removeAfterReadSlots = downloadPreferences.removeAfterReadSlots.get()
        if (removeAfterReadSlots == -1) return

        // Determine which chapter should be deleted and enqueue
        val currentChapterPosition = chapterList.indexOf(currentChapter)
        val chapterToDelete = chapterList.getOrNull(currentChapterPosition - removeAfterReadSlots)

        // If chapter is completely read, no need to download it
        chapterToDownload = null

        if (chapterToDelete != null) {
            enqueueDeleteReadChapters(chapterToDelete)
        }
    }

    /**
     * Saves the chapter progress (last read page and whether it's read)
     * if incognito mode isn't on.
     */
    private suspend fun updateChapterProgress(
        readerChapter: ReaderChapter,
        page: Page,
        rendered: Position,
        anchorSecondNumber: Int?,
        serverChoice: BookProgress?,
        serverPageCount: Int,
    ) {
        val bookUrl = readerChapter.chapter.url
        val journal = if (!incognitoMode && bookUrl.startsWith(KomgaSource.BOOK_URL_PREFIX) &&
            '/' in bookUrl.removePrefix(KomgaSource.BOOK_URL_PREFIX)
        ) ProgressJournal(Injekt.get<Application>()) else null
        if (serverChoice != null && (page.status is Page.State.Error ||
                journal?.resolve(bookUrl, serverChoice, useLocal = false) != true)
        ) return
        val position = when {
            journal != null && rendered.completed ->
                rendered.komgaFinish(serverPageCount, journal.read(bookUrl)) ?: return
            anchorSecondNumber != null && !rendered.completed ->
                rendered.preservingAnchor(anchorSecondNumber, journal?.read(bookUrl), readerChapter.pages?.size ?: 0)
                    ?: return
            else -> rendered
        }

        if (!incognitoMode && page.status !is Page.State.Error) {
            readerChapter.chapter.last_page_read = position.page - 1

            // SY --> Komiho: 进程内回填章节总页数（WebDAV 等远程章节的历史/书签进度展示用）
            readerChapter.pages?.let { ChapterPageCountMemo.put(readerChapter.chapter.url, it.size) }
            // SY <--

            if (position.completed) {
                updateChapterProgressOnComplete(readerChapter)
            }

            if (journal != null) {
                // Komga tracks the page being read now, including when a finished book is reopened.
                readerChapter.chapter.read = position.completed
                if (lastPendingKomgaBookKey != null && lastPendingKomgaBookKey != bookUrl) flushKomgaProgress()
                val now = SystemClock.elapsedRealtime()
                val nextCount = komgaPagesSinceSync + 1
                val delay = komgaSyncDelayMs(now, lastKomgaSyncElapsedMs, nextCount, position.completed)
                val shouldSyncNow = delay == 0L
                journal.record(
                    bookUrl,
                    position,
                    scheduleNow = shouldSyncNow,
                )
                if (shouldSyncNow) {
                    komgaFlushTimer?.cancel()
                    komgaFlushTimer = null
                    komgaPagesSinceSync = 0
                    lastKomgaSyncElapsedMs = now
                    lastPendingKomgaBookKey = null
                } else {
                    komgaPagesSinceSync = nextCount
                    lastPendingKomgaBookKey = bookUrl
                    komgaFlushTimer?.cancel()
                    komgaFlushTimer = progressWrites.after(delay) { flushKomgaProgress(afterIdle = true) }
                }
            }

            updateChapter.await(
                ChapterUpdate(
                    id = readerChapter.chapter.id!!,
                    read = readerChapter.chapter.read,
                    // Komiho: 进度必须一并落库 —— 这行曾在批量清理同步代码时被误删，导致
                    // chapters.last_page_read 永远停在 0，历史进度与「继续阅读」永远回到第一页
                    // （本地 / SMB / WebDAV 全中招，编译与运行期都没有任何信号）。别再精简掉。
                    lastPageRead = readerChapter.chapter.last_page_read.toLong(),
                ),
            )
            // The conflict UI must observe the rendered position, never a speculative selection.
            if (journal != null) committedKomgaBook.value = bookUrl

        }
    }

    private suspend fun updateChapterProgressOnComplete(readerChapter: ReaderChapter) {
        readerChapter.chapter.read = true

        deleteChapterIfNeeded(readerChapter)

        val markDuplicateAsRead = libraryPreferences.markDuplicateReadChapterAsRead.get()
            .contains(LibraryPreferences.MARK_DUPLICATE_CHAPTER_READ_EXISTING)
        if (!markDuplicateAsRead) return

        val duplicateUnreadChapters = unfilteredChapterList
            .mapNotNull { chapter ->
                if (
                    !chapter.read &&
                    chapter.isRecognizedNumber &&
                    chapter.chapterNumber.toFloat() == readerChapter.chapter.chapter_number
                ) {
                    ChapterUpdate(id = chapter.id, read = true)
                } else {
                    null
                }
            }
        updateChapter.awaitAll(duplicateUnreadChapters)
        // SY -->
        duplicateUnreadChapters.forEach { chapterUpdate ->
            val chapter = unfilteredChapterList.first { it.id == chapterUpdate.id }
            deleteChapterIfNeeded(ReaderChapter(chapter))
        }
        // SY <--
    }

    fun restartReadTimer() {
        history.resume(SystemClock.elapsedRealtime())
    }

    // Capture the last drawn chapter before dispatching IO. A toolbar switch can already
    // have installed the next chapter while its first image is still loading.
    fun updateHistory() {
        history.pause(SystemClock.elapsedRealtime())?.let(::saveHistory)
    }

    private fun saveHistory(snapshot: HistoryUpdate) {
        progressWrites.submit { upsertHistory.await(snapshot) }
    }

    /**
     * Called from the activity to load and set the next chapter as active.
     */
    suspend fun loadNextChapter(): ReaderChapter? {
        val target = state.value.viewerChapters?.nextChapter ?: return null
        return loadAdjacent(target)
    }

    /**
     * Called from the activity to load and set the previous chapter as active.
     */
    suspend fun loadPreviousChapter(): ReaderChapter? {
        val target = state.value.viewerChapters?.prevChapter ?: return null
        return loadAdjacent(target)
    }

    /**
     * Returns the currently active chapter.
     */
    private fun getCurrentChapter(): ReaderChapter? {
        return state.value.currentChapter
    }

    fun getSource() = manga?.source?.let { sourceManager.getOrStub(it) } as? HttpSource

    fun getChapterUrl(): String? {
        val sChapter = getCurrentChapter()?.chapter ?: return null
        val source = getSource() ?: return null

        return try {
            source.getChapterUrl(sChapter)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { "Reader error=${e.javaClass.simpleName}" }
            null
        }
    }

    /**
     * Bookmarks the currently active chapter.
     */
    // SY --> Komiho: 按页书签 —— 一本书（章节）可加多个，顶栏按钮在当前页加/取消。
    /** 在当前页切换书签：已标则取消，未标则新增。 */
    private val bookmarkWrites = ReaderProgressWrites(viewModelScope)
    private val pageBookmarks = ReaderPageBookmarks(bookmarkRepository, bookmarkWrites)

    fun toggleBookmarkAtCurrentPage(target: BookmarkPage) {
        if (state.value.activeBookmarkPage == target) pageBookmarks.toggle(target.chapterId, target.index)
    }

    fun addBookmark(target: BookmarkPage) {
        if (state.value.activeBookmarkPage == target) pageBookmarks.add(target.chapterId, target.index)
    }

    fun removeBookmark(item: BookmarkItem) {
        if (state.value.activeBookmarkPage?.chapterId == item.chapterId) pageBookmarks.remove(item.id)
    }

    data class BookmarkPage(val chapterId: Long, val index: Int)

    fun observeBookmarks(chapterId: Long) = pageBookmarks.observe(chapterId)

    /** 打开本书签列表对话框。 */
    fun openBookmarksDialog() {
        mutableState.update { it.copy(dialog = Dialog.Bookmarks) }
    }

    // SY <--

    // SY -->
    fun toggleBookmark(chapterId: Long, bookmarked: Boolean) {
        val chapter = chapterList.find { it.chapter.id == chapterId }?.chapter ?: return
        chapter.bookmark = bookmarked
        bookmarkWrites.submitChapterBookmark(chapterId, bookmarked, chapter.last_page_read.toLong()) { update ->
            updateChapter.await(update)
        }
    }
    // SY <--

    private fun bookFlags(
        chapter: ReaderChapter? = state.value.currentChapter,
        seriesId: Long? = manga?.id,
    ): tachiyomi.core.common.preference.Preference<Int>? {
        val id = chapter?.chapter?.id ?: return null
        if (seriesId == null || chapter.chapter.manga_id != seriesId) return null
        return readerPreferences.bookFlags(seriesId, id)
    }

    fun modeAt(scope: ReaderSettingScope): ReadingMode = ReadingMode.fromPreference(when (scope) {
        ReaderSettingScope.BOOK -> (bookFlags()?.get() ?: 0) and ReadingMode.MASK
        ReaderSettingScope.SERIES -> manga?.readingMode?.toInt()
        ReaderSettingScope.GLOBAL -> readerPreferences.defaultReadingMode.get()
    })

    fun orientationAt(scope: ReaderSettingScope): ReaderOrientation = ReaderOrientation.fromPreference(when (scope) {
        ReaderSettingScope.BOOK -> (bookFlags()?.get() ?: 0) and ReaderOrientation.MASK
        ReaderSettingScope.SERIES -> manga?.readerOrientation?.toInt()
        ReaderSettingScope.GLOBAL -> readerPreferences.defaultOrientationType.get()
    })

    private fun writeBookFlag(mask: Int, flag: Int) {
        val pref = bookFlags() ?: return
        val next = replaceReaderFlag(pref.get(), mask, flag)
        if (next == 0) pref.delete() else pref.set(next)
    }

    fun setModeAt(scope: ReaderSettingScope, mode: ReadingMode) {
        if (scope == ReaderSettingScope.SERIES) {
            manga?.id?.let { readerPreferences.seriesFollowsDefault(it).set(mode == ReadingMode.DEFAULT) }
            setMangaReadingMode(mode)
            return
        }
        val old = getMangaReadingMode()
        if (scope == ReaderSettingScope.BOOK) {
            writeBookFlag(ReadingMode.MASK, mode.flagValue)
        } else if (mode != ReadingMode.DEFAULT) readerPreferences.defaultReadingMode.set(mode.flagValue)
        mutableState.update { it.copy(scopeRevision = it.scopeRevision + 1) }
        if (old != getMangaReadingMode()) viewModelScope.launch { eventChannel.send(Event.RecreateViewer) }
    }

    fun setOrientationAt(scope: ReaderSettingScope, orientation: ReaderOrientation) {
        if (scope == ReaderSettingScope.SERIES) {
            setMangaOrientationType(orientation)
            return
        }
        val old = getMangaOrientation()
        if (scope == ReaderSettingScope.BOOK) {
            writeBookFlag(ReaderOrientation.MASK, orientation.flagValue)
        } else if (orientation != ReaderOrientation.DEFAULT) readerPreferences.defaultOrientationType.set(orientation.flagValue)
        mutableState.update { it.copy(scopeRevision = it.scopeRevision + 1) }
        val resolved = getMangaOrientation()
        if (old != resolved) viewModelScope.launch { eventChannel.send(Event.SetOrientation(resolved)) }
    }

    /**
     * Returns the viewer position used by this manga or the default one.
     */
    fun getMangaReadingMode(resolveDefault: Boolean = true): Int =
        resolveReadingMode(resolveDefault, includeBook = true)

    fun inheritedModeAt(scope: ReaderSettingScope): ReadingMode =
        ReadingMode.fromPreference(resolveReadingMode(resolveDefault = true, includeBook = scope == ReaderSettingScope.BOOK))

    private fun resolveReadingMode(resolveDefault: Boolean, includeBook: Boolean): Int {
        val default = readerPreferences.defaultReadingMode.get()
        val manga = manga ?: return default
        val readingMode = ReadingMode.fromPreference(effectiveReaderFlag(
            bookFlags()?.takeIf { includeBook }?.get() ?: 0, ReadingMode.MASK, manga.readingMode.toInt(),
        ))
        // SY -->
        return when {
            // Komiho:「这本书是条漫」的会话记忆 —— 本书任意一章探测命中后，其余章节直接按条漫解析。
            // 少了这一条，换章会回落默认模式，然后新章重新探到长条再切一次（每章一次 viewer 翻转 +
            // 一次模式提示）；有了它，后续章节一开始就是条漫，探测照跑但不再改变模式。
            resolveDefault && readingMode == ReadingMode.DEFAULT &&
                readerPreferences.useAutoWebtoon.get() &&
                autoWebtoonMangaId == manga.id -> {
                ReadingMode.WEBTOON.flagValue
            }
            // MihonSY: 比例检测命中的当前章——内存级 effective 模式优先于标签/全局推断，
            // 仅当该章仍是激活章时生效（换章后自然失效，由新章重新检测）。
            resolveDefault && readingMode == ReadingMode.DEFAULT &&
                readerPreferences.useAutoWebtoon.get() &&
                autoWebtoonEffectiveChapter != null &&
                autoWebtoonEffectiveChapter == state.value.viewerChapters?.currChapter?.chapter?.url -> {
                ReadingMode.WEBTOON.flagValue
            }
            resolveDefault && readingMode == ReadingMode.DEFAULT && readerPreferences.useAutoWebtoon.get() -> {
                manga.defaultReaderType(manga.mangaType(sourceName = sourceManager.get(manga.source)?.name))
                    ?: default
            }
            resolveDefault && readingMode == ReadingMode.DEFAULT -> default
            else -> readingMode.flagValue
        }
        // SY <--
    }

    /**
     * Updates the viewer position for the open manga.
     */
    fun setMangaReadingMode(readingMode: ReadingMode) {
        val manga = manga ?: return
        // Komiho: 手动选择永远优先，并清掉自动条漫的内存标记 —— 以后把模式改回「默认」时
        // 重新从零探测，而不是沿用这次残留的「本书是条漫」记忆。
        autoWebtoonMangaId = null
        autoWebtoonEffectiveChapter = null
        runBlocking(Dispatchers.IO) {
            setMangaViewerFlags.awaitSetReadingMode(manga.id, readingMode.flagValue.toLong())
            if (state.value.viewerChapters != null) {
                // Komiho (2026-10-14): 不重置 requestedPage —— 它随翻页实时维护（`updateChapterProgress`
                // 每次翻页写它；`ChapterLoader` 按 intent page 设好），而重建后 PagerViewer /
                // WebtoonViewer 的首帧布局正是按它定位。上游那行取的是 DB 阅读进度 last_page_read：
                // 普通阅读时二者相等，但无痕模式（`:1154` 的 if 不写 last_page_read）与「从书签/
                // 续读跳页进入」时会不一致 → 切阅读模式把用户弹回旧页。与 c9fc3269 同口径。
                val refreshed = getManga.await(manga.id)
                mutableState.update { it.copy(manga = refreshed) }
                eventChannel.send(Event.ReloadViewerChapters)
            }
        }
    }

    /**
     * Returns the orientation type used by this manga or the default one.
     */
    fun getMangaOrientation(resolveDefault: Boolean = true): Int =
        resolveOrientation(resolveDefault, includeBook = true)

    fun inheritedOrientationAt(scope: ReaderSettingScope): ReaderOrientation =
        ReaderOrientation.fromPreference(resolveOrientation(resolveDefault = true, includeBook = scope == ReaderSettingScope.BOOK))

    private fun resolveOrientation(resolveDefault: Boolean, includeBook: Boolean): Int {
        val default = readerPreferences.defaultOrientationType.get()
        val orientation = ReaderOrientation.fromPreference(effectiveReaderFlag(
            bookFlags()?.takeIf { includeBook }?.get() ?: 0, ReaderOrientation.MASK, manga?.readerOrientation?.toInt() ?: 0,
        ))
        return when {
            resolveDefault && orientation == ReaderOrientation.DEFAULT -> default
            else -> orientation.flagValue
        }
    }

    /**
     * Updates the orientation type for the open manga.
     */
    fun setMangaOrientationType(orientation: ReaderOrientation) {
        val manga = manga ?: return
        viewModelScope.launchIO {
            setMangaViewerFlags.awaitSetOrientation(manga.id, orientation.flagValue.toLong())
            if (state.value.viewerChapters != null) {
                // Komiho (2026-10-14): 同 setMangaReadingMode —— 不重置 requestedPage，让重建后的
                // viewer 停在当前页（理由详见该处注释）。
                val refreshed = getManga.await(manga.id)
                mutableState.update { it.copy(manga = refreshed) }
                eventChannel.send(Event.SetOrientation(getMangaOrientation()))
                eventChannel.send(Event.ReloadViewerChapters)
            }
        }
    }

    // SY -->
    fun toggleCropBorders(): Boolean {
        val readingMode = getMangaReadingMode()
        val isPagerType = ReadingMode.isPagerType(readingMode)
        val isWebtoon = ReadingMode.WEBTOON.flagValue == readingMode
        return if (isPagerType) {
            readerPreferences.cropBorders.toggle()
        } else if (isWebtoon) {
            readerPreferences.cropBordersWebtoon.toggle()
        } else {
            readerPreferences.cropBordersContinuousVertical.toggle()
        }
    }
    // SY <--

    /**
     * Generate a filename for the given [manga] and [page]
     */
    private fun generateFilename(
        manga: Manga,
        page: ReaderPage,
    ): String {
        val chapter = page.chapter.chapter
        val filenameSuffix = " - ${page.number}"
        return DiskUtil.buildValidFilename(
            "${manga.title} - ${chapter.name}",
            DiskUtil.MAX_FILE_NAME_BYTES - filenameSuffix.byteSize(),
        ) + filenameSuffix
    }

    fun showMenus(visible: Boolean) {
        mutableState.update { it.copy(menuVisible = visible) }
    }

    // SY -->
    fun showEhUtils(visible: Boolean) {
        mutableState.update { it.copy(ehUtilsVisible = visible) }
    }

    // Komiho (2026-10-14): 这里原先有两个单字段 setter（setIndexChapterToShift /
    // setIndexPageToShift）与一套「双页配对快照」API（rememberDoublePageShift /
    // clearDoublePageShift）。它们都属于那套「跨 viewer 重建保存配对」的尝试 —— 实测被否掉：
    // 记录会随翻页过期，重放反而把当前页配到跨页第二位（跳了下页、转回来还是上一页），
    // 且反复旋转会累积偏移。现在由 `ReaderActivity.alignDoublePageShiftToCurrentPage()` 按
    // 当前位置现算对齐，配对状态不再跨重建保存，这些 API 与相应 State 字段一并删除。

    fun openChapterListDialog() {
        // Komiho: 打开列表前先把服务器进度拉回来（见 refreshChaptersFromKomga），失败静默用本地数据
        refreshChaptersFromKomga()
        mutableState.update { it.copy(dialog = Dialog.ChapterList) }
    }

    private var chapterProgressRefresh: Job? = null

    private fun refreshChaptersFromKomga(includeSeries: Boolean = false) {
        val m = manga ?: return
        if (m.source != KomgaSource.ID || !m.url.startsWith(KomgaSource.SERIES_URL_PREFIX)) return
        if (chapterProgressRefresh?.isActive == true) return
        val urlsBeforeFetch = chapterList.map { it.chapter.url }
        val changesBeforeFetch = directoryChanges.toMap()
        chapterProgressRefresh = viewModelScope.launchIO {
            try {
                val context = Injekt.get<Application>()
                val connection = KomgaPreferences(context).connections()
                    .firstOrNull { m.url.contains("/" + it.readerScope() + "/") } ?: return@launchIO
                val client = KomgaApiClient(connection)
                val journal = ProgressJournal(context)
                val journalBeforeFetch = urlsBeforeFetch.associateWith { journal.read(it) }
                val seriesId = m.url.substringAfterLast('/')
                if (includeSeries) {
                    val detail = client.getSeriesDetail(seriesId)
                    check(detail.id == seriesId)
                    KomgaDbBridge.ensureManga(client, detail)
                }
                val directory = KomgaDbBridge.ensureChapters(client, seriesId, m.id)
                val fresh = loadReaderChapters(directory.keys)
                val progress = buildMap {
                    for (chapter in fresh) {
                        val url = chapter.chapter.url
                        val book = directory[url] ?: continue
                        val current = journal.read(url)
                        val position = chapterDirectoryPosition(
                            current.seededCataloguePosition(Position.from(book)), journalBeforeFetch[url], current,
                        )
                        put(url, ChapterDirectoryProgress(position, book.media.pagesCount))
                    }
                }
                withUIContext {
                    // Swipes do not show the adjacent-loading dialog. Wait for either kind
                    // of switch before retiring a neighbor that may be becoming current.
                    chapterSwitch.withLock {
                        if (!closingReader) {
                            installKomgaDirectory(fresh, progress)
                            // Preserve a selection or page drawn while this request was in flight.
                            for ((key, prior) in changesBeforeFetch) {
                                if (key in progress && directoryChanges[key] === prior) directoryChanges.remove(key)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (includeSeries) directoryRequested = false
                logcat { "Komga chapter directory unavailable: ${e.javaClass.simpleName}" }
            }
        }
    }

    private fun installKomgaDirectory(fresh: List<ReaderChapter>, progress: Map<String, ChapterDirectoryProgress>) {
        // Re-read the active volume after network, database and journal IO. The reader can
        // have switched books while the snapshot was assembled.
        val curr = state.value.viewerChapters ?: return
        val previous = chapterList
        val existing = previous.associateBy { it.chapter.id }
        val online = fresh.map { row ->
            existing[row.chapter.id]?.also {
                it.chapter.name = row.chapter.name
                it.chapter.memo = row.chapter.memo
                it.chapter.source_order = row.chapter.source_order
                it.chapter.chapter_number = row.chapter.chapter_number
            } ?: row
        }
        val expanded = online.includingOpenBook(previous, curr.currChapter) { it.chapter.id }
        val index = expanded.indexOf(curr.currChapter)
        val updated = ViewerChapters(curr.currChapter, expanded.getOrNull(index - 1), expanded.getOrNull(index + 1))
        onlineChapters = online
        expandedChapters = expanded
        mutableState.installViewer(updated, progress)
    }

    fun setDoublePages(doublePages: Boolean) {
        mutableState.update { it.copy(doublePages = doublePages) }
    }

    fun openAutoScrollHelpDialog() {
        mutableState.update { it.copy(dialog = Dialog.AutoScrollHelp) }
    }

    fun openBoostPageHelp() {
        mutableState.update { it.copy(dialog = Dialog.BoostPageHelp) }
    }

    fun openRetryAllHelp() {
        mutableState.update { it.copy(dialog = Dialog.RetryAllHelp) }
    }

    fun toggleAutoScroll(enabled: Boolean) {
        mutableState.update { it.copy(autoScroll = enabled) }
    }

    fun setAutoScrollFrequency(frequency: String) {
        mutableState.update { it.copy(ehAutoscrollFreq = frequency) }
    }
    // SY <--

    fun setLoadingDialogVisible(visible: Boolean) {
        mutableState.update { it.withLoadingDialogVisible(visible) }
    }

    fun openReadingModeSelectDialog() {
        mutableState.update { it.copy(dialog = Dialog.ReadingModeSelect) }
    }

    fun openOrientationModeSelectDialog() {
        mutableState.update { it.copy(dialog = Dialog.OrientationModeSelect) }
    }

    fun openPageDialog(page: ReaderPage/* SY --> */, extraPage: ReaderPage? = null/* SY <-- */) {
        mutableState.update { it.copy(dialog = Dialog.PageActions(page, extraPage)) }
    }

    fun openSettingsDialog() {
        mutableState.update { it.copy(dialog = Dialog.Settings) }
    }

    fun closeDialog() {
        mutableState.update { it.copy(dialog = null) }
    }

    // SY --> Komiho: 加密本密码输入
    fun openArchivePasswordDialog() {
        mutableState.update { it.copy(dialog = Dialog.ArchivePassword()) }
    }

    fun submitArchivePassword(password: String) {
        CbzCrypto.setPassword(password)
        // SY --> Komiho: 渲染期页面错误弹的密码框没有经过 init 暂存，兜底当前章
        val chapter = archivePasswordChapter ?: getCurrentChapter() ?: return
        // SY <--
        mutableState.update { it.copy(dialog = null) }
        viewModelScope.launchIO {
            try {
                loadChapter(loader!!, chapter, archivePasswordPage)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (e is ArchivePasswordException) {
                    mutableState.update { it.copy(dialog = Dialog.ArchivePassword(wrongPassword = e.wrongPassword)) }
                    return@launchIO
                }
                logcat(LogPriority.ERROR) { "Reader error=${e.javaClass.simpleName}" }
            }
        }
    }
    // SY <--

    // SY --> Komiho: 加密 PDF 密码输入
    fun openPdfPasswordDialog(wrongPassword: Boolean = false) {
        mutableState.update { it.copy(dialog = Dialog.PdfPassword(wrongPassword = wrongPassword)) }
    }

    fun submitPdfPassword(password: String) {
        PdfPasswordHolder.current = password
        val chapter = archivePasswordChapter ?: getCurrentChapter() ?: return
        mutableState.update { it.copy(dialog = null) }
        viewModelScope.launchIO {
            try {
                loadChapter(loader!!, chapter, null)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                if (e is PdfPasswordException) {
                    mutableState.update { it.copy(dialog = Dialog.PdfPassword(wrongPassword = e.wrongPassword)) }
                    return@launchIO
                }
                logcat(LogPriority.ERROR) { "Reader error=${e.javaClass.simpleName}" }
            }
        }
    }
    // SY <--

    fun setBrightnessOverlayValue(value: Int) {
        mutableState.update { it.copy(brightnessOverlayValue = value) }
    }

    /**
     * Saves the image of the selected page on the pictures directory and notifies the UI of the result.
     * There's also a notification to allow sharing the image somewhere else or deleting it.
     */
    fun saveImage(useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        val filename = generateFilename(manga, page)

        // Pictures directory.
        val relativePath = if (readerPreferences.folderPerManga.get()) {
            DiskUtil.buildValidFilename(
                manga.title,
            )
        } else {
            ""
        }

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = page.stream!!,
                        name = filename,
                        location = Location.Pictures.create(relativePath),
                    ),
                    minkonPictures = MinkonFolder.pictureDir(context),
                )
                withUIContext {
                    notifier.onComplete(uri)
                    eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
                }
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    // SY -->
    fun saveImages() {
        val (firstPage, secondPage) = (state.value.dialog as? Dialog.PageActions ?: return)
        val viewer = state.value.viewer as? PagerViewer ?: return
        val isLTR = (viewer !is R2LPagerViewer) xor (viewer.config.invertDoublePages)
        val bg = viewer.config.pageCanvasColor

        if (firstPage.status != Page.State.Ready) return
        if (secondPage?.status != Page.State.Ready) return

        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val notifier = SaveImageNotifier(context)
        notifier.onClear()

        // Copy file in background.
        viewModelScope.launchNonCancellable {
            try {
                val uri = saveImages(
                    page1 = firstPage,
                    page2 = secondPage,
                    isLTR = isLTR,
                    bg = bg,
                    location = Location.Pictures.create(DiskUtil.buildValidFilename(manga.title)),
                    manga = manga,
                    minkonPictures = MinkonFolder.pictureDir(context),
                )
                eventChannel.send(Event.SavedImage(SaveImageResult.Success(uri)))
            } catch (e: Throwable) {
                notifier.onError(e.message)
                eventChannel.send(Event.SavedImage(SaveImageResult.Error(e)))
            }
        }
    }

    private fun saveImages(
        page1: ReaderPage,
        page2: ReaderPage,
        isLTR: Boolean,
        @ColorInt bg: Int,
        location: Location,
        manga: Manga,
        minkonPictures: com.hippo.unifile.UniFile? = null,
    ): Uri {
        val stream1 = page1.stream!!
        ImageUtil.findImageType(stream1) ?: throw Exception("Not an image")
        val stream2 = page2.stream!!
        ImageUtil.findImageType(stream2) ?: throw Exception("Not an image")
        val imageBitmap = ImageDecoder.newInstance(stream1())?.decode()!!
        val imageBitmap2 = ImageDecoder.newInstance(stream2())?.decode()!!

        val chapter = page1.chapter.chapter

        // Build destination file.
        val filenameSuffix = " - ${page1.number}-${page2.number}.jpg"
        val filename = DiskUtil.buildValidFilename(
            "${manga.title} - ${chapter.name}".takeBytes(MAX_FILE_NAME_BYTES - filenameSuffix.byteSize()),
        ) + filenameSuffix

        return imageSaver.save(
            image = Image.Page(
                inputStream = { ImageUtil.mergeBitmaps(imageBitmap, imageBitmap2, isLTR, 0, bg).inputStream() },
                name = filename,
                location = location,
            ),
            minkonPictures = minkonPictures,
        )
    }
    // SY <--

    /**
     * Shares the image of the selected page and notifies the UI with the path of the file to share.
     * The image must be first copied to the internal partition because there are many possible
     * formats it can come from, like a zipped chapter, in which case it's not possible to directly
     * get a path to the file and it has to be decompressed somewhere first. Only the last shared
     * image will be kept so it won't be taking lots of internal disk space.
     */
    fun shareImage(copyToClipboard: Boolean, useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        val filename = generateFilename(manga, page)

        try {
            viewModelScope.launchNonCancellable {
                destDir.deleteRecursively()
                val uri = imageSaver.save(
                    image = Image.Page(
                        inputStream = page.stream!!,
                        name = filename,
                        location = Location.Cache,
                    ),
                )
                eventChannel.send(if (copyToClipboard) Event.CopyImage(uri) else Event.ShareImage(uri, page))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR) { "Reader error=${e.javaClass.simpleName}" }
        }
    }

    // SY -->
    fun shareImages(copyToClipboard: Boolean) {
        val (firstPage, secondPage) = (state.value.dialog as? Dialog.PageActions ?: return)
        val viewer = state.value.viewer as? PagerViewer ?: return
        val isLTR = (viewer !is R2LPagerViewer) xor (viewer.config.invertDoublePages)
        val bg = viewer.config.pageCanvasColor

        if (firstPage.status != Page.State.Ready) return
        if (secondPage?.status != Page.State.Ready) return
        val manga = manga ?: return

        val context = Injekt.get<Application>()
        val destDir = context.cacheImageDir

        try {
            viewModelScope.launchNonCancellable {
                destDir.deleteRecursively()
                val uri = saveImages(
                    page1 = firstPage,
                    page2 = secondPage,
                    isLTR = isLTR,
                    bg = bg,
                    location = Location.Cache,
                    manga = manga,
                )
                eventChannel.send(if (copyToClipboard) Event.CopyImage(uri) else Event.ShareImage(uri, firstPage, secondPage))
            }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR) { "Reader error=${e.javaClass.simpleName}" }
        }
    }
    // SY <--

    /**
     * Sets the image of the selected page as cover and notifies the UI of the result.
     */
    fun setAsCover(useExtraPage: Boolean) {
        // SY -->
        val page = if (useExtraPage) {
            (state.value.dialog as? Dialog.PageActions)?.extraPage
        } else {
            (state.value.dialog as? Dialog.PageActions)?.page
        }
        // SY <--
        if (page?.status != Page.State.Ready) return
        val manga = manga ?: return
        val stream = page.stream ?: return

        viewModelScope.launchNonCancellable {
            val result = try {
                manga.editCover(Injekt.get(), stream())
                if (manga.isLocal() || manga.favorite) {
                    SetAsCoverResult.Success
                } else {
                    SetAsCoverResult.AddToLibraryFirst
                }
            } catch (e: Exception) {
                SetAsCoverResult.Error
            }
            eventChannel.send(Event.SetCoverResult(result))
        }
    }

    enum class SetAsCoverResult {
        Success,
        AddToLibraryFirst,
        Error,
    }

    sealed interface SaveImageResult {
        class Success(val uri: Uri) : SaveImageResult
        class Error(val error: Throwable) : SaveImageResult
    }

    private val renderedProgress = RenderedPageProgress { page, end ->
        // If the preview has not drawn yet, persistDrawnPage will read the latest spread.
        mutableState.update { current ->
            if (current.bookmarkPage?.chapterId == page.chapter.chapter.id && current.currentPage == page.number) {
                current.copy(currentPageEnd = end)
            } else current
        }
    }
    private val progressWrites = ReaderProgressWrites(viewModelScope)
    private var progressDraw: OneShotPreDrawListener? = null
    private var waitingForDraw: Pair<ReaderPage, Position>? = null
    @Volatile private var directoryRequested = false

    fun onPageInvalidated(page: ReaderPage) {
        renderedProgress.invalidate(page)
    }

    fun onPageRendered(page: ReaderPage, displayedSecond: ReaderPage?) {
        renderedProgress.render(page, displayedSecond)?.let { commitRendered(page, it) }
    }

    internal fun requestServerPage(key: String, expected: BookProgress, index: Int, jump: (Int) -> Unit) {
        val chapter = state.value.currentChapter?.takeIf { it.chapter.url == key } ?: return
        val target = chapter.pages?.getOrNull(index) ?: return
        val shown = renderedProgress.requestServer(target, expected)
        if (shown == null) {
            jump(index)
        } else {
            renderedProgress.visiblePosition(shown)?.let { commitRendered(shown, it) }
        }
    }

    internal fun waitingForServerSecond(second: ReaderPage?, decoded: ReaderPage?) =
        renderedProgress.waitingForServerSecond(second, decoded)

    internal fun cancelServerPage() {
        val target = renderedProgress.cancelServer() ?: return
        progressDraw?.removeListener()
        progressDraw = null
        waitingForDraw = null
        // Reopening the choice abandons the previous jump. Return to the actual
        // drawn page so a late image cannot become a normal turn under the dialog.
        val current = state.value
        val viewer = current.viewer ?: return
        if (current.currentChapter !== target.chapter) return
        val local = current.bookmarkPage?.takeIf { it.chapterId == target.chapter.chapter.id } ?: return
        if (viewer is PagerViewer && restoreDrawnHalf(viewer, local.index)) return
        val page = target.chapter.pages?.getOrNull(local.index) ?: return
        viewer.moveToPage(page)
    }

    /** A distant server jump may already have recycled the local holder. Re-select its
     * original slot only if this viewer still has the exact half that reached pre-draw. */
    internal fun restoreDrawnHalf(pager: PagerViewer, index: Int): Boolean {
        val current = state.value
        if (pager !== current.viewer || current.activeBookmarkPage?.index != index) return false
        val saved = savedState.get<String>(KomgaSplitResume.SAVED_HALF) ?: return false
        val parent = current.currentChapter?.pages?.getOrNull(index) ?: return false
        val half = pager.insertedHalf(parent) ?: return false
        KomgaSplitResume.confirmedHalf(half, splitSideFor(pager, half), saved, savedState["rendered_chapter_page"])
            ?: return false
        pager.moveToPage(half)
        return true
    }

    private fun commitRendered(page: ReaderPage, position: Position) {
        waitingForDraw = page to position
        scheduleProgressDraw()
    }

    internal fun onPagerSettled() {
        if (waitingForDraw != null && progressDraw == null) scheduleProgressDraw()
    }

    /** Coalesce selections made before drawing. Recheck the active view and spread at the frame boundary. */
    private fun scheduleProgressDraw() {
        if (closingReader || !komgaRecovery.state.value.foreground) return
        val candidate = waitingForDraw ?: return
        val viewer = state.value.viewer ?: return
        val view = viewer.getView()
        progressDraw?.removeListener()
        progressDraw = view.doOnPreDraw {
            progressDraw = null
            if (closingReader || waitingForDraw !== candidate || state.value.viewer !== viewer ||
                !komgaRecovery.state.value.foreground || !view.isShown
            ) return@doOnPreDraw
            val (page, position) = candidate
            // A prepared off-screen holder can finish decoding before the scroll starts.
            // Keep the candidate until idle or replacement, without polling on every frame.
            if (viewer is PagerViewer && !viewer.showsPage(page)) return@doOnPreDraw
            if (viewer is WebtoonViewer && !viewer.showsPage(page)) return@doOnPreDraw
            waitingForDraw = null
            if (renderedProgress.visiblePosition(page) != position || page.status is Page.State.Error) return@doOnPreDraw
            persistDrawnPage(page, position)
        }
        view.invalidate()
    }

    private fun persistDrawnPage(page: ReaderPage, position: Position) {
        // Take the lock in selection order before dispatching disk IO.
        val choice = renderedProgress.confirmServer(page)
        if (!incognitoMode && manga?.source == KomgaSource.ID) {
            val pager = state.value.viewer as? PagerViewer
            val saved = savedState.get<String>(KomgaSplitResume.SAVED_HALF)
            val half = when {
                pager == null || position.completed || choice != null -> null
                page is InsertPage -> KomgaSplitResume.token(page, splitSideFor(pager, page))
                saved != null && directoryOpen == null && pager.config.doublePages && pager.config.dualPageSplit &&
                    !pager.config.dualPageRotateToFit && pager.isCurrentItem(page to null) &&
                    page.chapter.chapter.url != komgaResume.conflictingBook ->
                    KomgaSplitResume.confirmedHalf(
                        page, splitSideFor(pager is L2RPagerViewer, true, pager.config.dualPageInvert),
                        saved, savedState["rendered_chapter_page"],
                    )
                else -> null
            }
            page.chapter.chapter.id?.let { splitResume.displayed(it, half) }
            if (saved != half) savedState[KomgaSplitResume.SAVED_HALF] = half
        }
        if (directoryOpen != null && page.chapter === getCurrentChapter()) directoryOpen = null
        if (renderedProgress.repeatedSplitDraw(page) && choice == null) return
        val second = renderedProgress.displayedSecond(page)
        val anchorSecondNumber = renderedProgress.anchorSecondNumber(page)
        var serverPageCount = 0
        if (!incognitoMode && manga?.source == KomgaSource.ID) {
            val chapter = page.chapter.chapter
            val prior = directoryChanges[chapter.url] ?: state.value.komgaDirectoryProgress[chapter.url]
            serverPageCount = prior?.pageCount?.takeIf { it > 0 }
                ?: (page.chapter.pageLoader as? KomgaPageLoader)?.fetchedPageCount?.takeIf { it > 0 }
                ?: KomgaNameCache.pageCount(chapter.memo)
            val previous = BookProgress(baseline = prior?.position)
            val projected = when {
                choice != null -> position.forServerPageCount(serverPageCount, choice.conflict?.completed == true)
                position.completed -> position.komgaFinish(serverPageCount, previous)
                else -> position.preservingAnchor(anchorSecondNumber, previous, page.chapter.pages?.size ?: 0)
            }
            if (projected != null) directoryChanges[chapter.url] = ChapterDirectoryProgress(projected, serverPageCount)
        }
        page.chapter.requestedPage = page.index
        chapterPageIndex = page.index
        mutableState.update { current ->
            current.copy(
                currentPage = page.number,
                currentPageEnd = second?.number ?: page.number,
                bookmarkPage = page.chapter.chapter.id?.let { id -> BookmarkPage(id, page.index) },
            )
        }
        if (!incognitoMode) page.chapter.chapter.id?.let { id ->
            history.displayed(id, SystemClock.elapsedRealtime())?.let(::saveHistory)
            val count = page.chapter.pages?.size ?: 0
            val atEnd = position.completed || anchorSecondNumber == count
            savedState["rendered_chapter_page"] = longArrayOf(
                id, (position.page - 1).toLong(), if (atEnd) count.toLong() else 0L,
            )
        }
        progressWrites.submit {
            updateChapterProgress(page.chapter, page, position, anchorSecondNumber, choice, serverPageCount)
        }
        if (directoryRequested || page.chapter.pageLoader !is KomgaPageLoader) return
        directoryRequested = true
        refreshChaptersFromKomga(includeSeries = true)
    }

    // Komiho V2 (R-3) <--

    /**
     * Enqueues this [chapter] to be deleted when [deletePendingChapters] is called. The download
     * manager handles persisting it across process deaths.
     */
    private fun enqueueDeleteReadChapters(chapter: ReaderChapter) {
        if (!chapter.chapter.read) return
        val manga = manga ?: return

        viewModelScope.launchNonCancellable {
            downloadManager.enqueueChaptersToDelete(listOf(chapter.chapter.toDomainChapter()!!), manga)
        }
    }

    /**
     * Deletes all the pending chapters. This operation will run in a background thread and errors
     * are ignored.
     */
    private fun deletePendingChapters() {
        viewModelScope.launchNonCancellable {
            if (downloadManagerHandle.isInitialized() || DownloadPendingDeleter.hasPending(Injekt.get<Application>())) {
                downloadManager.deletePendingChapters()
            }
            tempFileManager.deleteTempFiles()
        }
    }

    @Immutable
    data class State(
        val manga: Manga? = null,
        val scopeRevision: Int = 0,
        val viewerChapters: ViewerChapters? = null,
        val bookmarkPage: BookmarkPage? = null,
        val chapterListRevision: Int = 0,
        val komgaDirectoryProgress: Map<String, ChapterDirectoryProgress> = emptyMap(),
        val isLoadingAdjacentChapter: Boolean = false,
        val currentPage: Int = -1,

        /**
         * Viewer used to display the pages (pager, webtoon, ...).
         */
        val viewer: Viewer? = null,
        val dialog: Dialog? = null,
        val menuVisible: Boolean = false,
        @IntRange(from = -100, to = 100) val brightnessOverlayValue: Int = 0,

        // SY -->
        val currentPageEnd: Int = currentPage,
        val ehUtilsVisible: Boolean = false,
        val doublePages: Boolean = false,
        val dateRelativeTime: Boolean = true,
        val autoScroll: Boolean = false,
        val isAutoScrollEnabled: Boolean = false,
        val ehAutoscrollFreq: String = "",
        // SY <--
    ) {
        val currentChapter: ReaderChapter?
            get() = viewerChapters?.currChapter

        val totalPages: Int
            get() = currentChapter?.pages?.size ?: -1

        // A swipe can draw the new page before the chapter is installed. A directory jump
        // can install the chapter first. Keep the draw intact until both belong together.
        internal val activeBookmarkPage: BookmarkPage?
            get() = bookmarkPage?.takeIf {
                it.chapterId == currentChapter?.chapter?.id && currentPage in 1..totalPages &&
                    currentPage - 1 == it.index
            }

        internal fun canJumpFrom(target: BookmarkPage?, index: Int): Boolean =
            target != null && target == activeBookmarkPage && index in 0 until totalPages

        // The loading observer also emits its current value after an Activity is recreated.
        internal fun withLoadingDialogVisible(visible: Boolean): State = when {
            visible -> copy(dialog = Dialog.Loading)
            dialog == Dialog.Loading -> copy(dialog = null)
            else -> this
        }
    }

    sealed interface Dialog {
        data object Loading : Dialog
        data object Settings : Dialog
        data object ReadingModeSelect : Dialog
        data object OrientationModeSelect : Dialog

        // SY -->
        data object ChapterList : Dialog
        // SY --> Komiho: 阅读器内按页书签列表对话框
        data object Bookmarks : Dialog
        // SY <--

        data class PageActions(
            val page: ReaderPage/* SY --> */,
            val extraPage: ReaderPage? = null, /* SY <-- */
        ) : Dialog

        // SY --> Komiho: 加密归档密码输入对话框
        data class ArchivePassword(
            val wrongPassword: Boolean = false,
        ) : Dialog
        // SY <--

        // SY --> Komiho: 加密 PDF 密码输入对话框
        data class PdfPassword(
            val wrongPassword: Boolean = false,
        ) : Dialog
        // SY <--

        // SY -->
        data object AutoScrollHelp : Dialog
        data object RetryAllHelp : Dialog
        data object BoostPageHelp : Dialog
        // SY <--
    }

    sealed interface Event {
        data object ReloadViewerChapters : Event
        // MihonSY: 自动模式切换（内存生效，不落库）后按当前解析模式重建 viewer
        data object RecreateViewer : Event
        data object PageChanged : Event

        /** Komiho: 同步拉到更靠后的进度 → 跟随跳页（只在用户还没翻页时发出）。 */
        data class JumpToPage(val page: Int) : Event
        data class SetOrientation(val orientation: Int) : Event
        data class SetCoverResult(val result: SetAsCoverResult) : Event

        data class SavedImage(val result: SaveImageResult) : Event
        data class ShareImage(
            val uri: Uri,
            val page: ReaderPage/* SY --> */,
            val secondPage: ReaderPage? = null, /* SY <-- */
        ) : Event
        data class CopyImage(val uri: Uri) : Event
    }
}
