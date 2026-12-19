package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.widget.FrameLayout
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.doOnPreDraw
import androidx.core.view.children
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.viewpager.widget.ViewPager
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.util.system.IReaderPageRipple
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.KomgaSplitResume
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderItem
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.loadTarget
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderNetworkPanel
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageKeys
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.ViewerNavigation.NavigationRegion
import eu.kanade.tachiyomi.util.EnhanceBurst
import eu.kanade.tachiyomi.util.waifu2x.Waifu2x
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.injectLazy
import kotlin.math.abs
import kotlin.math.min

// Physical chapter order works for both RTL and LTR and never advances into another volume.
internal fun ReaderPage.decodeAhead(forward: Boolean): ReaderPage? {
    val pages = chapter.pages ?: return null
    if (pages.getOrNull(index) !== this) return null
    return pages.getOrNull(index + if (forward) 2 else -2)
}

/** A bound holder only calls loadPage once. After Home, normal read-ahead
 * restores just one page behind the selection, even if both holders survived. */
internal suspend fun ReaderPage.resumeScanNeighbours(held: (ReaderPage) -> Boolean) {
    val loader = chapter.pageLoader as? KomgaPageLoader ?: return
    for (forward in listOf(false, true)) {
        val page = decodeAhead(forward) ?: continue
        if (page.status == Page.State.Queue && held(page)) loader.loadPage(page)
    }
}

// The image decoder only needs this holder to represent a single physical page.
// A neighbouring spread affects the size of the window, not this page's pixels.
internal fun ReaderPage.isInteriorSingleScan(): Boolean {
    if (this is InsertPage || hasSplitPage) return false
    val pages = chapter.pages ?: return false
    return index in 2..(pages.lastIndex - 2) && pages[index] === this
}

// Keep two full physical pages on both sides. A nearby known split can turn a
// single step into half a page and would otherwise make a mixed book resize on every turn.
internal fun ReaderPage.hasScanNeighbours(imageWidth: Int, imageHeight: Int, splitting: Boolean): Boolean {
    if (imageHeight < 3328 || !isInteriorSingleScan()) return false
    // Keep the existing 4096+ tier. Shorter pages only need extra time if the
    // pixel count is also high, e.g. a 2496 × 3328 scan, but not a narrow strip.
    if (imageHeight < 4096 && imageWidth.toLong() * imageHeight < 8_000_000L) return false
    return !splitting || !hasNearbySplit()
}

internal fun ReaderPage.hasNearbySplit(): Boolean {
    val pages = chapter.pages ?: return false
    val physical = (this as? InsertPage)?.parent ?: this
    if (pages.getOrNull(index) !== physical) return false
    return (index - 2..index + 2).any { pages.getOrNull(it)?.hasSplitPage == true }
}

// The opaque Komga opening hint lasts until the visible image or its error.
// Recheck on selection and retry. A normal chapter change has no such cover.
internal val PagerViewer.pageProgressCovered: Boolean
    get() = isHoldingPage || activity.isOpeningKomgaReader

/** When several turns outrun drawing, compare against the image the reader actually saw.
 * A return from two failed forward turns is still ahead of it and wants the first half.
 * A second consecutive back turn is behind it and wants the last half of a late spread. */
internal fun PagerPreparedCache.backTurnTarget(
    previous: ReaderPage?,
    waitingForDraw: Boolean,
    displayed: PagerPreparedCache.PageKey?,
): PagerPreparedCache.PageKey? {
    if (previous == null || layoutPending) return null
    if (waitingForDraw) {
        if (displayed == null || previous.index >= displayed.index) return null
        val anchor = previous.chapter.pages?.getOrNull(displayed.index) ?: return null
        if (key(anchor, null) != displayed) return null
    }
    return key(previous, null)
}

/**
 * Implementation of a [Viewer] to display pages with a [ViewPager].
 */
@Suppress("LeakingThis")
abstract class PagerViewer(val activity: ReaderActivity) : Viewer {

    val scope = MainScope()

    /** Komiho: 合并中的适配器重建任务（见 [refreshAdapter]），null = 没有待办。 */
    private var refreshJob: Job? = null

    /**
     * Komiho: 上一次「真正重建」时的成像指纹（见 `ViewerConfig.imageFingerprint()`）。
     * 构造时先按当前偏好记下基线，随后 config 里各 register 的首发回调就会因指纹相同而被跳过。
     */
    private var lastImageFingerprint: String? = null

    /**
     * View pager used by this viewer. It's abstract to implement L2R, R2L and vertical pagers on
     * top of this class.
     */
    val pager = createPager()

    /**
     * Komiho: 「覆盖翻页」的会话控制 + 叠加绘制层（见 [PageFlipController]）。
     * 翻页判定仍归 [pager]，这里只负责钉住当前页与进度换算。
     */
    internal val pageFlip = PageFlipController(this)

    /**
     * Komiho: pager 的宿主容器。叠加层必须画在 pager **之上**，而 [getView] 只能返回一个
     * View，所以再包一层 FrameLayout（与 `WebtoonViewer` 的 `frame` 同一个套路）。
     */
    private val pagerFrame = FrameLayout(activity)

    /**
     * Configuration used by the pager, like allow taps, scale mode on images, page transitions...
     */
    val config = PagerConfig(this, scope)

    // SY（A+B，Page 流畅度优化）：预处理结果缓存 + 相邻页预热。
    // 借鉴 webtoon「解码好了等你滑」：翻页选定后，后台提前把相邻页的
    // stream 物化/处理/增强预解码做完，holder 实例化时直接命中缓存。
    val preparedCache = PagerPreparedCache(splitSide = { page ->
        if (config.dualPageSplitActive && !config.dualPageRotateToFit) splitSideFor(this, page) else null
    })

    /**
     * Komiho: 宽页「居中留白」结果缓存。
     *
     * [ImageUtil.addHorizontalCenterMargin] 是「整图解码 → 补白 → 整图重新编码」的重量级操作，
     * 而宽页（EPUB 里 4:1 的 logo、跨页插图这类）在打开、adapter 重建、预载、翻页时会各 setImage
     * 一次，同一页能被处理很多遍 —— 现象就是一翻到那张图就卡住。这里按「页号 + 视图高度」缓存
     * 处理后的字节，只付一次代价。
     */
    internal data class WidePageKey(val identity: Any, val height: Int, val canvasColor: Int)

    private val widePageCache = object : android.util.LruCache<WidePageKey, ByteArray>(MAX_WIDE_PAGE_CACHE_BYTES) {
        override fun sizeOf(key: WidePageKey, value: ByteArray): Int = value.size
    }

    internal fun cachedWidePage(key: WidePageKey): ByteArray? = widePageCache.get(key)

    internal fun cacheWidePage(key: WidePageKey, bytes: ByteArray) {
        // 单页超过总量 1/4 就不进缓存，免得把一整本大图都顶出去。
        if (bytes.size <= MAX_WIDE_PAGE_CACHE_BYTES / 4) widePageCache.put(key, bytes)
    }

    fun clearWidePageCache() = widePageCache.evictAll()

    /** 预热串行锁：避免前后两页同时跑 Lanczos 预解码打满 CPU（教训同 offscreen 调高）。 */
    private val prewarmMutex = kotlinx.coroutines.sync.Mutex()

    /**
     * Komiho P1：预热「意图代数」。每次翻页自增；排队等锁的预热任务若发现代数已变，
     * 说明用户又翻了页、目标已过期，直接放弃（避免白跑一次 1–3 秒的 GPU 增强）。
     */
    private val prewarmGeneration = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Adapter of the pager.
     */
    private val adapter = PagerViewerAdapter(this)

    /**
     * Currently active item. It can be a chapter page or a chapter transition.
     */
    /* [EXH] private */
    var currentPage: ReaderItem? = null

    private val uiPreferences: UiPreferences by injectLazy()
    private var heldFrame: FrameLayout? = null
        set(value) {
            if (field === value) return
            field = value
            // A page can fail during prefetch, before we put the previous page over it.
            pager.children.filterIsInstance<PagerPageHolder>().forEach { it.updateErrorVisibility() }
        }
    internal val isHoldingPage: Boolean get() = heldFrame != null

    // Avoid composing a progress ring for covered or off-screen E Ink pages.
    internal fun deferPageProgress(item: Any): Boolean =
        uiPreferences.isEinkModeActive && (pageProgressCovered || !isCurrentItem(item))
    private var heldStatus: ReaderNetworkPanel? = null
    private var rippleTarget: ReaderPage? = null
    private var rippleForward = true
    private var pendingTiming: ReaderPage? = null
    private var tapTarget: Any? = null
    private var pendingPrevious: PagerPreparedCache.PageKey? = null
    private var displayedSplitAnchor: PagerPreparedCache.PageKey? = null
    private var finishingReverse = false
    private var openingHalf: String? = null
    @Volatile internal var splitResumePage: ReaderPage? = null
        private set
    private var selectedAt = 0L
    private var wasPrepared = false
    private var nextGcSampleAt = 0L

    /** ART's log only lists selected collections. Sample totals after a frame, without an idle timer. */
    private fun sampleGcIfRequested() {
        val now = SystemClock.uptimeMillis()
        if (now < nextGcSampleAt || !Log.isLoggable("ReaderMem", Log.DEBUG)) return
        nextGcSampleAt = now + 10_000
        Log.d(
            "ReaderMem",
            "gcCount=${Debug.getRuntimeStat("art.gc.gc-count")} " +
                "gcMs=${Debug.getRuntimeStat("art.gc.gc-time")} " +
                "blockingGcCount=${Debug.getRuntimeStat("art.gc.blocking-gc-count")} " +
                "blockingGcMs=${Debug.getRuntimeStat("art.gc.blocking-gc-time")}",
        )
    }

    private fun heldStatusGravity(menuVisible: Boolean): Int =
        Gravity.CENTER_HORIZONTAL or (if (menuVisible) Gravity.CENTER_VERTICAL else Gravity.TOP)

    internal fun onReaderMenuVisibilityChanged(visible: Boolean) {
        val panel = heldStatus ?: return
        val gravity = heldStatusGravity(visible)
        if ((panel.layoutParams as FrameLayout.LayoutParams).gravity != gravity) {
            panel.updateLayoutParams<FrameLayout.LayoutParams> { this.gravity = gravity }
        }
    }

    private var originalAccessibility: Int? = null

    private fun clearHeldFrame() {
        originalAccessibility?.let { pager.importantForAccessibility = it }
        originalAccessibility = null
        val frame = heldFrame
        heldFrame = null
        heldStatus = null
        if (frame != null) {
            pagerFrame.removeView(frame)
            val bmp = (frame.background as? BitmapDrawable)?.bitmap
            frame.background = null
            if (bmp != null && !bmp.isRecycled) bmp.recycle()
        }
    }

    private fun beginDisplayChange(previous: ReaderItem?, next: ReaderItem, forward: Boolean, continuingTurn: Boolean) {
        if (splitResumePage !== next) clearSplitResume()
        rippleTarget = null
        pendingTiming = next as? ReaderPage
        // A late split or regrouped spread completes the original request. A newly
        // ready holder must not erase the seconds already spent waiting for it.
        if (!continuingTurn) selectedAt = SystemClock.uptimeMillis()
        val target = (next as? ReaderPage)?.let(::getPageHolder)
        wasPrepared = !continuingTurn && target?.displayReady == true
        if (target?.displayReady == true) onDisplayStateChanged(target)
        if (previous !is ReaderPage || next !is ReaderPage ||
            (!uiPreferences.isEinkModeActive && next.chapter.pageLoader !is KomgaPageLoader)
        ) {
            clearHeldFrame()
            return
        }
        rippleTarget = next
        rippleForward = forward
        if (target?.displayFailed == true) pagerFrame.post { onDisplayStateChanged(target) }
        if (target?.displayReady == true || (target?.displayFailed == true && target.transportFailurePage == null)) return
        if (heldFrame != null) {
            showHeldStatus(next)
            return
        }
        holdDisplayedPage(previous, next)
    }

    private fun holdDisplayedPage(previous: ReaderPage, next: ReaderPage, fromWindow: Boolean = false) {
        // A ready holder may still be behind the opening hint until pre-draw.
        // It has never been shown. Freezing it here would route a failed jump
        // to the held-frame retry panel underneath that hint.
        if (activity.isOpeningKomgaReader) return
        val old = getPageHolder(previous) ?: return
        if (!old.displayReady || old.width <= 0 || old.height <= 0) return
        val layer = FrameLayout(activity)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            !fromWindow && !uiPreferences.isEinkModeActive && pagerFrame.isHardwareAccelerated
        ) {
            // After a slide the window can already contain the empty target. Freeze just
            // the previous holder, before another failed turn detaches it from the pager.
            if (!freezeHardwarePage(old, layer)) return
        } else if (!copyHeldPage(old, layer, fromWindow)) {
            return
        }
        heldFrame = layer.apply {
            heldStatus = ReaderNetworkPanel(activity).also {
                layer.addView(
                    it,
                    FrameLayout.LayoutParams(
                        LayoutParams.WRAP_CONTENT,
                        LayoutParams.WRAP_CONTENT,
                        heldStatusGravity(activity.viewModel.state.value.menuVisible),
                    ),
                )
            }
            // Only the visible recovery panel should offer actions to accessibility services.
            originalAccessibility = pager.importantForAccessibility
            pager.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            pagerFrame.addView(layer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        showHeldStatus(next)
    }

    private fun drawHeldPage(old: PagerPageHolder, canvas: Canvas) {
        // The holder leaves margins transparent. A fresh RGB_565 bitmap would show black there.
        canvas.drawColor(config.overlayColor)
        old.draw(canvas)
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private fun freezeHardwarePage(old: PagerPageHolder, layer: FrameLayout): Boolean {
        // Drawing hardware-backed tiles into a software Bitmap can silently leave a blank page.
        return try {
            val picture = Picture()
            val canvas = picture.beginRecording(old.width, old.height)
            try {
                drawHeldPage(old, canvas)
            } finally {
                picture.endRecording()
            }
            layer.background = Bitmap.createBitmap(picture).toDrawable(activity.resources)
            true
        } catch (_: OutOfMemoryError) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun copyHeldPage(old: PagerPageHolder, layer: FrameLayout, fromWindow: Boolean): Boolean {
        val bitmap = try {
            createBitmap(old.width, old.height, Bitmap.Config.RGB_565)
        } catch (_: OutOfMemoryError) {
            return false
        }
        try {
            if (fromWindow) {
                // Hardware-backed bitmaps can draw as a blank sheet on a software
                // canvas. Request the last presented buffer before a distant jump.
                val location = IntArray(2)
                old.getLocationInWindow(location)
                val source = Rect(0, 0, old.width, old.height).apply { offset(location[0], location[1]) }
                PixelCopy.request(activity.window, source, bitmap, { result ->
                    if (result == PixelCopy.SUCCESS && heldFrame === layer) {
                        layer.background = bitmap.toDrawable(activity.resources)
                    } else {
                        // A cached target may already have replaced the layer.
                        bitmap.recycle()
                    }
                }, android.os.Handler(activity.mainLooper))
            } else {
                drawHeldPage(old, Canvas(bitmap))
                layer.background = bitmap.toDrawable(activity.resources)
            }
        } catch (_: RuntimeException) {
            bitmap.recycle()
            return false
        } catch (_: OutOfMemoryError) {
            bitmap.recycle()
            return false
        }
        return true
    }

    private fun showHeldStatus(page: ReaderPage, onRetry: (() -> Unit)? = null) {
        if (onRetry == null) {
            val spread = adapter.joinedItems.getOrNull(pager.currentItem)
            val first = spread?.first as? ReaderPage
            val last = spread?.second as? ReaderPage
            if (first != null && last != null && (page === first || page === last) &&
                first.chapter === last.chapter && last.number == first.number + 1
            ) {
                heldStatus?.show(activity.getString(R.string.komga_reader_loading_spread, first.number, last.number), null)
                return
            }
        }
        val message = when {
            onRetry == null -> R.string.komga_reader_loading_page
            activity.viewModel.isKomgaNetworkConnected -> R.string.komga_reader_failed_page
            else -> R.string.komga_reader_waiting_page
        }
        heldStatus?.show(activity.getString(message, page.number), onRetry)
    }

    private var scanWindowTrimmed = false
    private var resumeExpandedScan = false
    private var scanWindowCheckPending = false
    private val scanBudget = ScanNeighbourBudget()
    private val splitBudget = SplitNeighbourBudget()

    // Keep the default three holders. Only the cache and a serial decode slot
    // expand, and only after a decoded half has actually been shown.
    private fun updateSplitWindow(holder: PagerPageHolder) {
        if (scanWindowTrimmed || prefetchPaused || !holder.isAttachedToWindow ||
            !isCurrentItem(holder.item) || !holder.displayReady
        ) return
        val eligible = holder.decodedHalf != null && holder.page.chapter === adapter.currentChapter &&
            holder.page.chapter.pageLoader is KomgaPageLoader && config.dualPageSplitActive &&
            !config.dualPageRotateToFit && uiPreferences.isEinkModeActive
        val info = if (eligible) {
            ActivityManager.MemoryInfo().also {
                activity.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it)
            }
        } else null
        val limit = if (info == null) SplitHistory.OFF else splitBudget.choose(
            info.totalMem, info.availMem, info.threshold, info.lowMemory,
            uiPreferences.isEinkGrayscaleActive, pager.width.toLong() * pager.height,
        )
        preparedCache.retainSplitHistory(limit)
        logSplit { preparedCache.splitStats() }
        if (preparedCache.retainHalves) prewarmSplitNeighbours()
    }

    private fun prewarmSplitNeighbours() {
        if (prefetchPaused || !preparedCache.retainHalves) return
        val current = currentPage as? ReaderPage ?: return
        val generation = preparedCache.generation
        for (forward in listOf(lastPrewarmForward, !lastPrewarmForward)) {
            val next = adapter.secondSplitNeighbour(current, forward) ?: continue
            val key = preparedCache.key(next, null)
            if (getPageHolder(next) != null || preparedCache.get(key)?.pendingSplitDecode == false) continue
            val file = next.loadTarget
            scope.launch {
                // Komga already fetches the file. Never occupy the decode slot while waiting.
                val status = withTimeoutOrNull(1_200L) {
                    file.statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
                }
                if (status != Page.State.Ready) return@launch
                prewarmMutex.withLock {
                    if (generation != preparedCache.generation || prefetchPaused || !preparedCache.retainHalves ||
                        currentPage !== current ||
                        adapter.secondSplitNeighbour(current, forward) !== next || getPageHolder(next) != null ||
                        key != preparedCache.key(next, null) || file.status != Page.State.Ready ||
                        preparedCache.get(key)?.pendingSplitDecode == false
                    ) return@withLock
                    prepareShared(next, null, pager.height, splitAhead = true)
                }
            }
        }
    }

    internal fun allowsOriginalScan(): Boolean =
        !scanWindowTrimmed && uiPreferences.isMonochromeEink && !uiPreferences.isEinkGrayscaleActive &&
            !config.doublePages && !config.dualPageRotateToFit && !config.automaticBackground &&
            !config.imageCropBorders && !config.imageCropBordersAggressive &&
            config.imageScaleType == SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE &&
            readerPrefs.enhancementMode.get() == 0 && readerPrefs.denoiseLevel.get() == 0 &&
            readerPrefs.gammaValueOrNull() == null && !readerPrefs.monochromeFilterEnabled().get() &&
            !readerPrefs.invertedColors.get() && !readerPrefs.brightnessFilter.get() && !readerPrefs.contrastFilter.get() &&
            displayPreferences.displayProfile.get().isBlank() &&
            eu.kanade.tachiyomi.data.coil.TachiyomiImageDecoder.displayProfile == null

    private val displayPreferences: BasePreferences by injectLazy()

    private fun setScanWindow(limit: Int) {
        if (limit != 2) resumeExpandedScan = false
        if (pager.offscreenPageLimit == limit) return
        pager.offscreenPageLimit = limit
    }

    // A slow neighbour may reveal a spread after the current scan expanded the window.
    // Let the adapter finish inserting the half before dropping only the outer holders.
    // If a drag intervenes, the idle callback checks the settled selection again.
    private fun checkSplitWindow() {
        if (!isIdle || pager.offscreenPageLimit != 2 || !config.dualPageSplitActive) return
        scope.launch {
            if (!isIdle || pager.offscreenPageLimit != 2 || !config.dualPageSplitActive ||
                config.dualPageRotateToFit || prefetchPaused
            ) return@launch
            val selected = currentPage as? ReaderPage ?: return@launch
            if (selected.chapter === adapter.currentChapter && selected.hasNearbySplit()) {
                setScanWindow(config.offscreenPageLimit)
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun trimMemory(level: Int) {
        if (level < ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        prewarmGeneration.incrementAndGet()
        preparedCache.clear()
        clearWidePageCache()
        if (shouldTrimExtraScanNeighbours(level)) {
            // Keep the current page and its immediate neighbors. Removing only the
            // outer holders lets the adapter release their tiles without a rebind.
            scanWindowTrimmed = true
            scanBudget.onPressure()
            splitBudget.onPressure()
            setScanWindow(config.offscreenPageLimit)
        }
    }

    private fun updateScanWindow(holder: PagerPageHolder) {
        // Ignore a pre-draw callback posted just before a trim or a short stop.
        if (scanWindowTrimmed || prefetchPaused || !holder.displayReady) return
        scanWindowCheckPending = false
        val page = holder.page
        val eligible = holder.tiledPortrait && page.chapter.pageLoader is KomgaPageLoader &&
            page.hasScanNeighbours(holder.imageSWidth, holder.imageSHeight, config.dualPageSplitActive) &&
            !config.doublePages && !config.dualPageRotateToFit &&
            uiPreferences.isEinkModeActive && !uiPreferences.isEinkGrayscaleActive &&
            readerPrefs.enhancementMode.get() == 0 && readerPrefs.denoiseLevel.get() == 0
        val info = if (eligible) {
            ActivityManager.MemoryInfo().also {
                activity.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it)
            }
        } else null
        val expand = info != null && scanBudget.canExpand(info.totalMem, info.availMem, info.threshold, info.lowMemory)
        val limit = if (expand) 2 else config.offscreenPageLimit
        if (BuildConfig.DEBUG && Log.isLoggable("ReaderMem", Log.DEBUG)) {
            Log.d(
                "ReaderMem",
                "scanWindow=$limit eligible=$eligible available=${info?.availMem} threshold=${info?.threshold} " +
                    "src=${holder.imageSWidth}x${holder.imageSHeight} view=${holder.width}x${holder.height} " +
                    "scale=${holder.imageMinScale} tile=${ImageUtil.hardwareBitmapThreshold}",
            )
        }
        setScanWindow(limit)
        if (resumeExpandedScan) {
            resumeExpandedScan = false
            // Run after the loader's lifecycle collector. A trim, turn or
            // edition change before dispatch must not restart old work.
            val identity = page.renderIdentity
            scope.launch {
                if (prefetchPaused || pager.offscreenPageLimit != 2 || currentPage !== page ||
                    page.renderIdentity !== identity || !holder.isAttachedToWindow
                ) return@launch
                page.resumeScanNeighbours { getPageHolder(it)?.isAttachedToWindow == true }
            }
        }
    }

    internal fun onDisplayLoading(holder: PagerPageHolder, page: ReaderPage) {
        if (isCurrentItem(holder.item)) showHeldStatus(page)
    }

    internal fun onDisplayStateChanged(holder: PagerPageHolder) {
        if (!isCurrentItem(holder.item)) return
        if (holder.displayFailed) {
            val failedPage = holder.transportFailurePage
            if (failedPage != null && heldFrame != null) {
                showHeldStatus(failedPage) { failedPage.chapter.pageLoader?.retryPage(failedPage) }
            } else {
                clearHeldFrame()
                rippleTarget = null
                activity.onPageDisplayFailed(holder.page)
            }
            return
        }
        pagerFrame.doOnPreDraw {
            if (!holder.isAttachedToWindow || !isCurrentItem(holder.item) || !holder.displayReady) return@doOnPreDraw
            if (!isIdle && previousHalf() != null) return@doOnPreDraw
            pendingPrevious = null
            // Never retain the chapter, bitmap or view just for direction tracking.
            displayedSplitAnchor = if (config.dualPageSplitActive && !config.dualPageRotateToFit) {
                preparedCache.key((holder.page as? InsertPage)?.parent ?: holder.page, null)
            } else null
            clearSplitResume()
            clearHeldFrame()
            activity.viewModel.onPagerSettled()
            val opened = activity.onPageDisplayReady(holder.page)
            if (holder.decodedHalf != null || preparedCache.retainHalves) {
                // The first image has priority. Speculation starts outside the draw callback.
                pagerFrame.post { updateSplitWindow(holder) }
            }
            if (opened || pendingTiming === holder.page || scanWindowCheckPending) {
                scanWindowCheckPending = false
                // Changing the limit populates the pager. Never do that inside pre-draw.
                if (holder.tiledPortrait || pager.offscreenPageLimit > 1) {
                    pagerFrame.post {
                        if (holder.isAttachedToWindow && isCurrentItem(holder.item)) updateScanWindow(holder)
                    }
                }
            }
            if (opened) {
                pagerFrame.post {
                    if (isCurrentItem(holder.item)) prewarmAdjacentPages(forward = true)
                }
            }
            if (pendingTiming === holder.page) {
                pendingTiming = null
                if (!opened && !activity.isOpeningKomgaReader) {
                    val start = selectedAt
                    val kind = if (wasPrepared) "ready-turn" else "load-turn"
                    val record = Runnable {
                        android.util.Log.d("MinkonFrame", "$kind elapsedMs=${SystemClock.uptimeMillis() - start}")
                        if (BuildConfig.DEBUG) sampleGcIfRequested()
                    }
                    if (Build.VERSION.SDK_INT >= 29 && pagerFrame.isHardwareAccelerated) {
                        pagerFrame.viewTreeObserver.registerFrameCommitCallback(record)
                    } else {
                        record.run()
                    }
                }
            }
            if (rippleTarget !== holder.page) return@doOnPreDraw
            rippleTarget = null
            if (uiPreferences.isEinkModeActive && uiPreferences.einkPageRipple.get() && pager.isHorizontalPager) {
                IReaderPageRipple.prepare(
                    rippleForward, this is R2LPagerViewer, pager.display?.rotation ?: 0,
                    uiPreferences.einkRippleSpeed.get(),
                )
            }
        }
    }

    /**
     * Viewer chapters to set when the pager enters idle mode. Otherwise, if the view was settling
     * or dragging, there'd be a noticeable and annoying jump.
     */
    private var awaitingIdleViewerChapters: ViewerChapters? = null

    /**
     * Whether the view pager is currently in idle mode. It sets the awaiting chapters if setting
     * this field to true.
     */
    private var isIdle = true
        set(value) {
            field = value
            if (value) {
                awaitingIdleViewerChapters?.let { viewerChapters ->
                    setChaptersDoubleShift(viewerChapters)
                    awaitingIdleViewerChapters = null
                    if (viewerChapters.currChapter.pages?.size == 1) {
                        adapter.nextTransition?.to?.let(activity::requestPreloadChapter)
                    }
                }
            }
        }

    private val pagerListener = object : ViewPager.SimpleOnPageChangeListener() {
        override fun onPageSelected(position: Int) {
            // SY -->
            if (pager.isRestoring) return
            // SY <--
            // Komiho (2026-10-25): 只有**拖动结算**才在这里计入连点。
            // 点击 / 音量键 / 翻页键已经在 moveRight/moveLeft 计过一次了；同一次翻页计两次的话，
            // 「落地」与「下一次点击」只隔 ~100ms，会让**慢速阅读**也被判成连点 —— 表现得就是
            // 「skip → NPU OK → skip」来回抖。判据必须是「一次用户操作 = 一次计数」。
            val item = adapter.joinedItems.getOrNull(position)?.first
            val userTurn = scrolledSinceSelection ||
                (item is ReaderPage && item.renderIdentity === tapTarget)
            if (scrolledSinceSelection) {
                scrolledSinceSelection = false
                EnhanceBurst.onTurn()
            }
            if (!activity.isScrollingThroughPages) {
                activity.hideMenu()
            }
            onPageChange(position, userTurn)
        }

        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            // Komiho: 翻书动画唯一的驱动源。拖动与 setCurrentItem(…, true) 都会走到这里，
            // 所以速度判定、边界、取消回弹全部沿用 ViewPager，不另写一套。
            pageFlip.onPageScrolled(position, positionOffset)
        }

        override fun onPageScrollStateChanged(state: Int) {
            isIdle = state == ViewPager.SCROLL_STATE_IDLE
            // Komiho (2026-10-01): 手指拖动期间让原生推理让位（见 [Waifu2x.setUiBusy]）。
            // 只认 DRAGGING、不认 SETTLING：抬手后的惯性动画很短，而批次大小本身已被时间窗口
            // 封顶（`waifu2x.cpp`），连惯性期也让位只会白白推迟出图。
            // 这套让位逻辑在原生里一直存在，但此前没有任何 Kotlin 调用点 —— 等于死代码。
            Waifu2x.setUiBusy(state == ViewPager.SCROLL_STATE_DRAGGING)
            // Komiho (2026-10-25): 记下「这次换页来自手指拖动」—— 拖动没有请求事件，
            // 只能在落地时补记一次连点计数（见 onPageSelected）。停稳即清，避免拖了又回去
            // 的那一次残留到下一个点击上。
            if (state == ViewPager.SCROLL_STATE_DRAGGING) {
                scrolledSinceSelection = true
            } else if (state == ViewPager.SCROLL_STATE_IDLE) {
                scrolledSinceSelection = false
            }
            // Komiho: 停稳即收尾（复位透明度/位移/叠加层）。放在这里而不是 onPageSelected，
            // 因为取消回弹（拖了一点又回去）不会触发 onPageSelected。
            pageFlip.onScrollStateChanged(state)
            if (isIdle) {
                completePreviousHalf()
                activity.viewModel.onPagerSettled()
                checkSplitWindow()
            }
        }
    }

    init {
        if (IReaderPageRipple.isIReader) {
            scope.launchIO {
                combine(uiPreferences.einkMode.changes(), uiPreferences.einkPageRipple.changes()) { einkMode, ripple ->
                    einkMode && ripple
                }.distinctUntilChanged().collect { enabled ->
                    if (enabled) IReaderPageRipple.detect()
                }
            }
        }
        pager.isVisible = false // Don't layout the pager yet
        pager.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        pager.isFocusable = false
        // Komiho: 翻书叠加层挂在 pager 之上。它不消费触摸（不可点击），因此点击/拖动/
        // 双指缩放全部照旧落到下面的 pager 与页 View。
        pagerFrame.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        pagerFrame.addView(pager)
        pagerFrame.addView(
            pageFlip.overlay,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        // Komiho: 点击翻页动画途中用户触摸 → 立刻落位，把控制权交回手势。
        // Komiho (2026-10-26): 折线不再跟按下位置（实测拖慢输入、点击/拖动常有掉帧般无响应）。
        // 恢复固定中点：倾角恒定，手势路径最短。
        pager.onTouchDownListener = { pageFlip.abortTapFlip() }
        // Open with one neighbour. Only expand after displaying a large unfiltered scan.
        pager.offscreenPageLimit = config.offscreenPageLimit
        pager.id = R.id.reader_pager
        pager.adapter = adapter
        pager.addOnPageChangeListener(pagerListener)
        pager.tapListener = { event ->
            val viewPosition = IntArray(2)
            pager.getLocationOnScreen(viewPosition)
            val pos = PointF(
                (event.rawX - viewPosition[0]) / pager.width,
                (event.rawY - viewPosition[1]) / pager.height,
            )
            when (config.navigator.getAction(pos)) {
                NavigationRegion.MENU -> activity.toggleMenu()
                NavigationRegion.NEXT -> moveToNext()
                NavigationRegion.PREV -> moveToPrevious()
                NavigationRegion.RIGHT -> moveRight()
                NavigationRegion.LEFT -> moveLeft()
            }
        }
        pager.longTapListener = f@{
            if (isHoldingPage) return@f false
            if (activity.viewModel.state.value.menuVisible || config.longTapEnabled) {
                val item = adapter.joinedItems.getOrNull(pager.currentItem)
                val firstPage = item?.first as? ReaderPage
                val secondPage = item?.second as? ReaderPage
                if (firstPage is ReaderPage) {
                    activity.onPageLongTap(firstPage, secondPage)
                    return@f true
                }
            }
            false
        }
        // Komiho (2026-10-04): E-Ink「不跟手翻页」——滑动只在抬手时结算一次，按位移主轴分派到
        // 现成的 moveRight/moveLeft（横向）或 moveDown/moveUp（纵向）：边界判断、navigateToPan
        // （放大后平移优先）全部沿用，不另写一套。换页本身经 moveXxx → setCurrentItem(
        // …, config.pageSlideAnimationsEnabled)，而它在 E-Ink 下恒为 false → 瞬时换页、无中间帧。
        pager.zoomedCenter = { (currentPage as? ReaderPage)?.let(::getPageHolder)?.zoomedCenter() }
        pager.swipePageListener = swipe@{ dx, dy ->
            val horizontal = abs(dx) >= abs(dy)
            when {
                horizontal && dx < 0 -> moveRight()
                horizontal && dx > 0 -> moveLeft()
                !horizontal && dy < 0 -> moveDown()
                !horizontal && dy > 0 -> moveUp()
            }
        }

        config.reloadChapterListener = {
            preparedCache.clear() // SY: 章节重载（如加密包换密码）后旧预处理结果一律作废
            clearWidePageCache()
            activity.reloadChapters(it)
        }

        config.imagePropertyChangedListener = {
            if (config.imagePropertyRefreshDeferred && !preparedCache.layoutPending &&
                config.imageFingerprint() != lastImageFingerprint
            ) preparedCache.beginLayoutChange()
            config.onImagePropertyChanged()
        }
        config.bindRefreshAdapter { refreshAdapter() }

        // 基线：此刻适配器就是按这些设置建的，所以紧接着的首发回调不该触发重建。
        lastImageFingerprint = config.imageFingerprint()

        config.navigationModeChangedListener = {
            val showOnStart = config.navigationOverlayOnStart || config.forceNavigationOverlay
            activity.binding.navigationOverlay.setNavigation(config.navigator, showOnStart)
        }
    }

    override fun destroy() {
        super.destroy()
        // Komiho (2026-10-16): 退出阅读器 / 切到 webtoon 时清掉「可见页」标记 —— 它是**章内页号**，
        // 留着会被下一个阅读会话或另一种阅读模式当成同一页：`abortProcessing` 的守卫会因此少打断
        // 一次、`MihonSyEnhancer` 也可能把一张并不在看的页当成可见页去重试（issue #8 那套逻辑
        // 依赖这个字段，不能再让它跨会话残留）。
        Waifu2x.visiblePageIndex = -1
        lastPreparePage = -1
        clearHeldFrame()
        rippleTarget = null
        pageFlip.release()
        // Komiho (2026-10-25): 连点节奏不该跨会话残留（否则刚退出时的翻页速度会带进下一本）。
        EnhanceBurst.reset()
        pager.removeCallbacks(prewarmWhenQuiet)
        scope.cancel()
        // Removing the whole pager need not call PagerAdapter.destroyItem.
        pager.children.filterIsInstance<PagerPageHolder>().forEach { it.release() }
        preparedCache.clear()
        clearWidePageCache()
    }

    /**
     * Creates a new ViewPager.
     */
    abstract fun createPager(): Pager

    /**
     * Returns the view this viewer uses.
     */
    override fun getView(): View {
        return pagerFrame
    }

    /**
     * Komiho: `joinedItems` 下标 → 当前项。翻书动画据此确认「这一页是 ReaderPage 还是
     * 章节过渡页」，也只有拿到具体项才能把参与翻页的两页认出来（不能靠 position 浮点）。
     */
    fun itemAt(position: Int): Any? = adapter.joinedItems.getOrNull(position)?.first

    /**
     * Komiho: 该位置当前是否为「双页合并」的一跨。
     *
     * 用于翻页动画的时长补偿：一屏承载两页内容时，相同时长下信息量翻倍、观感更快，
     * 所以双页那一跨要多给一点时间（见 `PageFlipController.tapFlipDuration`）。
     */
    fun isDoubleSpread(position: Int): Boolean =
        adapter.joinedItems.getOrNull(position)?.second != null

    // A key has no touch-down to settle the previous animation. Commit its target
    // before checking the next edge or pan direction, including an immediate reversal.
    // Leave an actual ViewPager drag or settle under the pager's control.
    private fun preparePageTurn(): Boolean {
        if (!isIdle) return false
        pageFlip.abortTapFlip()
        return isIdle
    }

    /**
     * Komiho (2026-10-25): 本次换页是不是**手指拖动**造成的。
     *
     * 拖动没有「请求」事件，只能在落地时补记一次连点计数；而点击翻页已经在
     * `moveRight/moveLeft` 记过，落地时不能再记（否则一次操作算两次，慢读也会被判成连点）。
     * 覆盖翻页全程不滚动 ⇒ 这里保持 false，不会重复计数。
     */
    private var scrolledSinceSelection = false

    fun applyDoubleTapZoom(enabled: Boolean) {
        for (i in 0 until pager.childCount) {
            (pager.getChildAt(i) as? PagerPageHolder)?.setDoubleTapZoomEnabled(enabled)
        }
    }

    /**
     * Returns the PagerPageHolder for the provided page
     */
    private fun getPageHolder(page: ReaderPage): PagerPageHolder? =
        pager.children
            .filterIsInstance<PagerPageHolder>()
            .firstOrNull { it.item.first == page || it.item.second == page }

    /**
     * [item] 是否为当前显示项（Komiho P3 判「可见页」用；双页时 item = page to extraPage）。
     */
    fun isCurrentItem(item: Any): Boolean = adapter.joinedItems.getOrNull(pager.currentItem) == item

    internal fun waitingForRequestedSecond(second: ReaderPage?, decoded: ReaderPage?): Boolean =
        adapter.waitingForRequestedSecond(second, decoded)

    /** Look up the actual slot in this layout. A saved page index can belong to another edition. */
    internal fun insertedHalf(parent: ReaderPage): InsertPage? {
        if (!config.dualPageSplitActive || config.dualPageRotateToFit) return null
        return adapter.joinedItems.firstNotNullOfOrNull { (item, partner) ->
            (item as? InsertPage)?.takeIf { partner == null && it.parent === parent }
        }
    }

    /** setCurrentItem may select an already decoded page before a smooth scroll reaches it. */
    internal fun showsPage(page: ReaderPage): Boolean {
        if (!isIdle || heldFrame != null) return false
        val holder = getPageHolder(page) ?: return false
        return holder.displayReady && holder.isShown && isCurrentItem(holder.item) &&
            holder.getGlobalVisibleRect(android.graphics.Rect())
    }

    /**
     * Komiho P3：可见页优先。
     *
     * 记下「最近一份开始跑的重活是第几页」，并在**可见页**开始跑时，若上一份是别的页，
     * 调 [Waifu2x.abortProcessing] 把它打断 —— 原生在 tile 边界返回（几十 ms），把 GPU 让给当前页。
     *
     * 为什么需要：GPU 只有一个引擎，且原生 `g_lock` 覆盖**整次推理**（双页一次 ≈2.5s）。
     * GPU 上没有优先级，谁先进 `nativeProcess` 谁先跑 ⇒ 快速连翻或单↔双页切换时，
     * 新可见页会被上一页/邻居的推理拖着排队（实测 5 次推理 wait 累积到 9.7s、total 12.1s，
     * 可见页排在第 3）。
     *
     * 安全性：[Waifu2x.process] 每次进入都会先 `nativeClearAbortProcessing()`，所以「打断」
     * 只对**当前正在跑的那一次**推理生效；对排队中的、以及后续任务都是空操作。
     */
    fun onPrepareStart(pageIndex: Int, visible: Boolean) {
        val previous = lastPreparePage
        lastPreparePage = pageIndex
        // Komiho (2026-10-01): 标记「当前可见页」，供 Waifu2x 的可见页优先闸门把这张页的推理
        // 排到预取之前（见 Waifu2x.prioritizeEnhancement）。只在 visible 时写 —— 预取调用点
        // 传 false，不能把它解读成「可见页已经换了」。
        if (visible) Waifu2x.visiblePageIndex = pageIndex
        if (!visible || previous < 0 || previous == pageIndex) return
        // Komiho (2026-10-16): 把「原生此刻在跑的页号」一起记下来 —— 这条打断会不会误伤可见页，
        // 看 running 就知道（守卫在 Waifu2x.abortProcessing 内，running == visiblePageIndex 时
        // 会拒绝打断并打 `Waifu2xAbort ... skip reason=protect-visible`）。
        prewarmLog("preempt page=$previous by-page=$pageIndex running=${Waifu2x.currentInferencePage()}")
        Waifu2x.abortProcessing()
    }

    /** 最近一份开始跑的重活是第几页（-1 = 还没跑过）。见 [onPrepareStart]。 */
    @Volatile
    private var lastPreparePage = -1

    /**
     * Called when a new page (either a [ReaderPage] or [ChapterTransition]) is marked as active
     */
    private fun onPageChange(position: Int, userTurn: Boolean = false, waitingPartner: ReaderPage? = null) {
        adapter.onSelectionChanged(position)
        val pagePair = adapter.joinedItems.getOrNull(position)
        val page = pagePair?.first
        if (page != null && currentPage != page) {
            tapTarget = null
            if (!userTurn && !finishingReverse) displayedSplitAnchor = null
            pendingPrevious = if (userTurn && pagePair.second == null) {
                preparedCache.backTurnTarget(
                    adapter.unresolvedPrevious(currentPage, page),
                    waitingForDraw = isHoldingPage || pendingTiming != null,
                    displayed = displayedSplitAnchor,
                )
            } else null
            scanWindowTrimmed = false
            val allowPreload = checkAllowPreload(page as? ReaderPage)
            val forward = when {
                finishingReverse || adapter.entersPreviousBook(currentPage, page) -> false
                currentPage is ReaderPage && page is ReaderPage -> {
                    // if both pages have the same number, it's a split page with an InsertPage
                    if (page.number == (currentPage as ReaderPage).number) {
                        // the InsertPage is always the second in the reading direction
                        page is InsertPage
                    } else {
                        page.number > (currentPage as ReaderPage).number
                    }
                }
                currentPage is ChapterTransition.Prev && page is ReaderPage ->
                    false
                else -> true
            }
            beginDisplayChange(currentPage, page, forward, continuingTurn = finishingReverse || page === waitingPartner)
            currentPage = page
            // Komiho (2026-10-25): 立刻更新「可见页」，不要等 holder 开始准备时才写
            // （见 onPrepareStart）。翻页瞬间若它仍指向旧页，`prewarm-far` 会判定「跑远了」
            // 而把**刚变成可见页**的那次推理打断 —— 实测一次会话 34 页因此被打断，
            // 表现就是「停在某页显示 skip」。这个标记同时是可见页优先与打断守卫的参考值。
            (page as? ReaderPage)?.let { Waifu2x.visiblePageIndex = it.index }
            when (page) {
                is ReaderPage -> onReaderPageSelected(page, allowPreload, forward, pagePair.second as? ReaderPage)
                is ChapterTransition -> {
                    activity.viewModel.clearVisibleKomgaPages()
                    onTransitionSelected(page)
                }
            }
        } else if (page is ReaderPage && page !is InsertPage) {
            activity.viewModel.refreshVisibleKomgaPages(page, pagePair.second as? ReaderPage)
        }
    }

    private fun checkAllowPreload(page: ReaderPage?): Boolean {
        // Page is transition page - preload allowed
        page ?: return true

        // Initial opening - preload allowed
        currentPage ?: return true

        // Allow preload for
        // 1. Going to next chapter from chapter transition
        // 2. Going between pages of same chapter
        // 3. Next chapter page
        return when (page.chapter) {
            (currentPage as? ChapterTransition.Next)?.to -> true
            (currentPage as? ReaderPage)?.chapter -> true
            adapter.nextTransition?.to -> true
            else -> false
        }
    }

    /**
     * Called when a [ReaderPage] is marked as active. It notifies the
     * activity of the change and requests the preload of the next chapter if this is the last page.
     */
    private fun onReaderPageSelected(page: ReaderPage, allowPreload: Boolean, forward: Boolean, extraPage: ReaderPage?) {
        val pages = page.chapter.pages ?: return
        logcat { "onReaderPageSelected: ${page.number}/${pages.size}" }
        activity.onPageSelected(page, extraPage)

        // Notify holder of page change
        getPageHolder(page)?.onPageSelected(forward)

        // Skip preload on inserts it causes unwanted page jumping
        if (page is InsertPage) {
            lastPrewarmForward = forward
            return
        }

        // Preload next chapter once we're within the last 5 pages of the current chapter
        val inPreloadRange = pages.size - page.number < 5
        if (inPreloadRange && allowPreload && page.chapter == adapter.currentChapter) {
            logcat { "Request preload next chapter because we're at page ${page.number} of ${pages.size}" }
            adapter.nextTransition?.to?.let(activity::requestPreloadChapter)
        }

        // SY（A）：相邻页预热（前+后各一页），解码好等用户翻
        if (!activity.isOpeningKomgaReader) prewarmAdjacentPages(forward)
    }

    /**
     * 预热当前页相邻页（offscreen=1 之外的"第 2 页"由此获得与 webtoon 同级的提前量）。
     * 双页合并配置（pair.second != null）会命中副作用分支，预热无意义，跳过。
     */
    // SY（OOM 降峰）：增强开启时预热解码含全流程，峰值更高——只预热 1 页。
    // Komiho P1：该页的**方向跟随阅读方向**（原先固定「下一页」，导致回翻永远无预热）；
    // 另加「意图代数 + 运行位置」两个状态：翻页后排队中的过期预热直接放弃、
    // GPU 上正在为已跑远的目标做的推理主动 abort，避免新目标被旧任务拖住。
    private val readerPrefs: ReaderPreferences by injectLazy()

    /**
     * Komiho (2026-10-16)：「跑远就打断」判定用的**参考页号**（页 index，-1 = 未知）。
     *
     * 与 [Waifu2x.currentInferencePage] 同坐标系（都是页 index；`pos=`/`pager.currentItem` 是
     * joinedItems 下标，**不能**拿来比）。首选 [Waifu2x.visiblePageIndex]——它由 holder 在真正
     * 可见时写入；尚未写过（刚进阅读器、holder 还没渲染出可见页）时退回当前 ViewPager 项的
     * 页号，否则「跑太远」的保护会整体失效。
     */
    /** 上一次预热用的方向（供 [onBurstSettled] 复用，避免猜错邻居）。 */
    private var lastPrewarmForward = true

    /** [onBurstSettled] 的节流时刻（多个 holder 会同时回调）。 */
    private var lastBurstSettleAt = 0L

    /**
     * Komiho (2026-10-25): 连点结束后补一次邻居预热。
     *
     * 预热只在**换页**时触发；连点期间它被 [EnhanceBurst] 挡掉之后，如果用户就此停下、
     * 不再翻页，邻居页会一直冷着 —— 表现就是「停下后要等很久预载才恢复」。
     * 补算链路只负责当前页，这里把邻居那一份补上（1 秒内只跑一次，多个 holder 同时回调也不会重复）。
     */
    fun onBurstSettled() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastBurstSettleAt < 1_000L) return
        lastBurstSettleAt = now
        // 直接走 prewarmAdjacentPages：它内部会判断「是否仍在连续阅读」，
        // 需要时自动延后到静默之后（见 prewarmWhenQuiet）。
        prewarmAdjacentPages(forward = lastPrewarmForward)
    }

    private fun currentPageIndexForAbortGuard(): Int {
        val visible = Waifu2x.visiblePageIndex
        if (visible >= 0) return visible
        return (adapter.joinedItems.getOrNull(pager.currentItem)?.first as? ReaderPage)?.index ?: -1
    }

    /**
     * Komiho (2026-10-25): **单飞准备** —— 同一页只算一次。
     *
     * 预载与 holder 都会准备同一页：预载正在算 N+1 时用户翻到 N+1，holder 只看自己的
     * `renderedKey`（没算过）就另起一次，两次抢同一把原生锁，先到的那次被 `prewarm-far`
     * 打断 —— 白算一遍，而且那一页最终可能落成 skip。
     *
     * 现在两个入口都走这里：先查缓存，再查「正在算」；命中就等它的结果，不重复烧推理。
     */
    suspend fun prepareShared(
        page: ReaderPage,
        extraPage: ReaderPage?,
        viewHeight: Int,
        splitAhead: Boolean = false,
    ): PagerPreparedPage? {
        if (extraPage != null && (page.status != Page.State.Ready || extraPage.status != Page.State.Ready)) return null
        val generation = preparedCache.generation
        val key = preparedCache.key(page, extraPage)
        if (preparedCache.layoutPending) return null
        val enhancementKey = readerPrefs.enhancementCacheKey()
        val cached = preparedCache.get(key)?.takeIf { it.enhancementKey == enhancementKey }
        if (cached != null && !(splitAhead && cached.pendingSplitDecode)) return cached

        val mine = CompletableDeferred<PagerPreparedPage?>()
        val existing = preparedCache.beginInFlight(key, enhancementKey, mine, promote = cached)
        if (existing != null) {
            eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                "Waifu2xPrefetch",
                "page=${page.index} join in-flight extra=${extraPage?.index ?: -1}",
            )
            return existing.await()?.takeIf {
                key == preparedCache.key(page, extraPage) && enhancementKey == readerPrefs.enhancementCacheKey()
            }
        }
        suspend fun publishSplitAhead() = withUIContext {
            if (prefetchPaused ||
                !preparedCache.canPublishSplitAhead(page, adapter.currentChapter, key, enhancementKey, generation)
            ) return@withUIContext
            onPageSplit(page, key.first)
        }
        var prepared: PagerPreparedPage? = null
        try {
            val result = PagerPagePreparer.preparePure(
                viewer = this,
                page = page,
                extraPage = extraPage,
                viewHeight = viewHeight,
                enhancementKey = enhancementKey,
                onWidePageAhead = if (splitAhead) ::publishSplitAhead else null,
                staged = cached,
            )
            if (key != preparedCache.key(page, extraPage) || enhancementKey != readerPrefs.enhancementCacheKey()) {
                // This bitmap has not been shared with a holder or entered the cache.
                result?.decodedBitmap?.recycle()
                return null
            }
            prepared = result
            val mayCache = !splitAhead ||
                !prefetchPaused && preparedCache.retainHalves && page.chapter === adapter.currentChapter
            if (result != null && mayCache) {
                preparedCache.put(key, result, generation)
            }
            return result
        } finally {
            // 必须无条件结束登记：等待方可能正卡在 await 上，漏一次就会永久挂住。
            preparedCache.endInFlight(key, enhancementKey, prepared)
        }
    }

    /**
     * Komiho (2026-10-25): 只在进度不超过这个百分比时才打断跑远的预载。
     *
     * 超过它说明这次推理快跑完了 —— 打断后仍要整页重算，比让它跑完更亏。
     * 70 的依据：单次约 540ms，70% ≈ 380ms，剩下 160ms 内完成的概率高。
     */
    private val ABORT_MAX_PROGRESS = 70

    /** 连点期间被推迟的预载，延后多久再试（`EnhanceBurst.EXIT_MS` 之后即可）。 */
    private val prewarmDeferMs = 300L

    /** 连点结束后的那次预载。 */
    private val prewarmWhenQuiet = Runnable {
        if (EnhanceBurst.isBursting || prefetchPaused) return@Runnable
        prewarmAdjacentPages(forward = lastPrewarmForward)
    }

    @Volatile
    private var prefetchPaused = false

    fun setPrefetchPaused(paused: Boolean) {
        if (prefetchPaused == paused) return
        prefetchPaused = paused
        if (paused) {
            pager.removeCallbacks(prewarmWhenQuiet)
            prewarmGeneration.incrementAndGet()
            runCatching { Waifu2x.abortProcessing(protectVisiblePage = true) }
        } else {
            scanWindowTrimmed = false
            // A turn may still be decoding. The first ready page will recheck
            // the budget before resuming work on either extra holder.
            resumeExpandedScan = pager.offscreenPageLimit == 2
            scanWindowCheckPending = true
            val holder = (currentPage as? ReaderPage)?.let(::getPageHolder)
            if (holder?.displayReady == true && isCurrentItem(holder.item) && !activity.isOpeningKomgaReader) {
                updateScanWindow(holder)
                updateSplitWindow(holder)
            }
            prewarmAdjacentPages(forward = lastPrewarmForward)
        }
    }

    private fun prewarmAdjacentPages(forward: Boolean) {
        lastPrewarmForward = forward
        if (prefetchPaused) return
        val enhancementOn = readerPrefs.enhancementMode.get() != 0
        val current = currentPage as? ReaderPage
        if (current != null && current.chapter.pageLoader is KomgaPageLoader &&
            !enhancementOn && readerPrefs.denoiseLevel.get() == 0 &&
            uiPreferences.isEinkGrayscaleActive && !config.doublePages
        ) {
            // Both direct neighbours already have holders. Use one serial slot for the
            // next physical image, sharing its result with the holder if the user catches up.
            val generation = prewarmGeneration.incrementAndGet()
            val next = current.decodeAhead(forward) ?: return
            val key = preparedCache.key(next, null)
            if (preparedCache.get(key) != null) return
            val height = pager.height
            scope.launchIO {
                // Never wait for the network while holding the decoder slot.
                val status = withTimeoutOrNull(1_200L) {
                    next.statusFlow.first { it == Page.State.Ready || it is Page.State.Error }
                }
                if (status != Page.State.Ready) return@launchIO
                prewarmMutex.withLock {
                    if (generation != prewarmGeneration.get() || !key.matches(next, null) ||
                        next.status != Page.State.Ready || preparedCache.get(key) != null ||
                        readerPrefs.enhancementMode.get() != 0 || readerPrefs.denoiseLevel.get() != 0
                    ) return@withLock
                    prepareShared(next, null, height)
                }
            }
            return
        }
        // Komiho (2026-10-25): **只在连点期间**让位，其余情况照常预载。
        // 预载的意义就是「翻过去时已经算完」，正常阅读（每页停留 1~3 秒）完全来得及；
        // 但连点时节奏 200~400ms/页，预载追不上，只会占住引擎让可见页排在自己后面，
        // 最后被 `prewarm-far` 打断、那一页落成 skip。这类场景推迟到连点结束再补。
        if (EnhanceBurst.isBursting) {
            pager.removeCallbacks(prewarmWhenQuiet)
            pager.postDelayed(prewarmWhenQuiet, prewarmDeferMs)
            prewarmLog("defer pos=${pager.currentItem} reason=bursting")
            return
        }
        val generation = prewarmGeneration.incrementAndGet()

        if (enhancementOn) {
            // Komiho (2026-10-16)：判据不再用「预热槽位」—— 它记的是 **joinedItems 下标**，而且在
            // 整个 prewarmMutex 临界区里一直保持（中间要等 Coil 线程与原生锁），实测滞后好几页：
            // 用户连翻 2 页就误判「跑远」⇒ 静默 abort 打断「此刻正在跑的那一次推理」，而那往往正是
            // **刚变成可见页自己的预解码**（issue #8 主根因：日志里 16 次 preempted 却一条 `preempt`
            // 都没有，被打断的正是 `from=prewarm#N` 的同页请求）。
            // 现在问原生「实际在跑哪一页」，只在确实跑远（相差 > 1 页）时才打断；打断本身还有
            // Waifu2x.abortProcessing 的可见页守卫兜第二道。
            val running = Waifu2x.currentInferencePage()
            val reference = currentPageIndexForAbortGuard()
            if (running >= 0 && reference >= 0 && abs(running - reference) > 1) {
                // Komiho (2026-10-25): **快跑完的就让它跑完**。
                // 单次推理约 540ms，实测被掐掉的那些多数已经跑到 400~600ms —— 掐在 90%
                // 之后仍要整页重算，代价比「让它跑完并进缓存」更大。只有还没跑多少时才值得打断。
                val progress = Waifu2x.progressPercent()
                val worthAborting = progress < 0 || progress <= ABORT_MAX_PROGRESS
                eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                    "Waifu2xAbort",
                    "want reason=prewarm-far running=$running ref=$reference " +
                        "progress=$progress abort=$worthAborting",
                )
                if (worthAborting) Waifu2x.abortProcessing()
            }
        }

        val positions = if (enhancementOn) {
            listOf(if (forward) pager.currentItem + 1 else pager.currentItem - 1)
        } else {
            listOf(pager.currentItem + 1, pager.currentItem - 1)
        }
        for (position in positions) {
            val pair = adapter.joinedItems.getOrNull(position)
            if (pair == null) {
                prewarmLog("skip pos=$position reason=no-item")
                continue
            }
            if (pair.second != null) {
                prewarmLog("skip pos=$position reason=dual-page-pair")
                continue // 双页合并模式：纯管线放弃，预热无收益
            }
            val next = pair.first as? ReaderPage
            if (next == null) {
                prewarmLog("skip pos=$position reason=not-ReaderPage(${pair.first?.javaClass?.simpleName})")
                continue
            }
            if (next is InsertPage) {
                prewarmLog("skip pos=$position reason=InsertPage")
                continue // 插入页没有自己的流，预热无意义
            }
            val key = preparedCache.key(next, pair.second as? ReaderPage)
            if (preparedCache.get(key) != null) {
                prewarmLog("skip pos=$position page=${next.index} reason=cache-hit")
                continue
            }
            // A trim or eviction does not invalidate the image in a live holder.
            if ((pager.offscreenPageLimit == 2 || next.hasSplitPage) && getPageHolder(next)?.displaysScan(next) == true) {
                prewarmLog("skip pos=$position page=${next.index} reason=ready-scan")
                continue
            }
            prewarmLog("launch pos=$position page=${next.index} gen=$generation")
            scope.launchIO {
                prewarmMutex.withLock {
                    // Komiho P1：等锁期间用户可能又翻了页 —— 目标过期就放弃，否则会白跑
                    // 一次昂贵的增强（GPU 1–3 秒），把真正需要的页面继续往后推。
                    if (generation != prewarmGeneration.get()) {
                        prewarmLog(
                            "abort page=${next.index} reason=stale-gen " +
                                "gen=$generation now=${prewarmGeneration.get()}",
                        )
                        return@withLock
                    }
                    // 拿到锁后复查：可能已被相邻预热或 holder 计算填入
                    if (preparedCache.get(key) != null) {
                        prewarmLog("abort page=${next.index} reason=cache-filled-while-waiting")
                        return@withLock
                    }
                    // Komiho P3：把预热也登记进「谁在跑」，这样可见页 holder 开始跑时能把它打断
                    // （否则新可见页会排在一条已无人要的预热推理后面，实测可拖到 +2.5s）。
                    onPrepareStart(pageIndex = next.index, visible = false)
                    // Komiho (2026-10-25): 走单飞准备（见 prepareShared）—— 若 holder 已经在算
                    // 同一页，就等它的结果，不重复烧一次推理。
                    val prepared = prepareShared(
                        page = next,
                        extraPage = pair.second as? ReaderPage,
                        viewHeight = pager.height,
                    )
                    prewarmLog(
                        "done page=${next.index} ok=${prepared != null} " +
                            "enhanceMs=${prepared?.enhanceElapsedMillis} " +
                            "layoutApplied=${prepared?.layoutApplied}",
                    )
                }
            }
        }
    }

    /**
     * Called when a [ChapterTransition] is marked as active. It request the
     * preload of the destination chapter of the transition.
     */
    private fun onTransitionSelected(transition: ChapterTransition) {
        logcat { "onTransitionSelected: $transition" }
        val toChapter = transition.to
        if (toChapter != null) {
            logcat { "Request preload destination chapter because we're on the transition" }
            activity.requestPreloadChapter(toChapter)
        } else if (transition is ChapterTransition.Next) {
            // No more chapters, show menu because the user is probably going to close the reader
            activity.showMenu()
        }
    }

    /**
     * Tells this viewer to set the given [chapters] as active. If the pager is currently idle,
     * it sets the chapters immediately, otherwise they are saved and set when it becomes idle.
     */
    override fun setChapters(chapters: ViewerChapters) {
        if (isIdle) {
            setChaptersDoubleShift(chapters)
        } else {
            awaitingIdleViewerChapters = chapters
        }
    }

    /**
     * Sets the active [chapters] on this pager.
     */
    private fun setChaptersInternal(chapters: ViewerChapters) {
        // Only settle an in-book turn if both pages still belong to this exact edition.
        pageFlip.finishTurnWithin(chapters.currChapter)
        // Komiho: 章节/页列表重建会让 holder 全部重造，进行中的翻书会话必须立刻收尾，
        // 否则它会攥着一个即将被回收的 View 去改 alpha。
        pageFlip.end()
        // Remove listener so the change in item doesn't trigger it
        pager.removeOnPageChangeListener(pagerListener)

        val forceTransition =
            config.alwaysShowChapterTransition ||
                adapter.joinedItems.getOrNull(pager.currentItem)?.first is ChapterTransition
        if (adapter.currentChapter !== chapters.currChapter) {
            preparedCache.retainSplitHistory(SplitHistory.OFF)
            setScanWindow(config.offscreenPageLimit)
        }
        if (pager.isGone || adapter.returningToSplit && adapter.currentChapter === chapters.currChapter) {
            val chapter = chapters.currChapter
            openingHalf = activity.viewModel.openingSplitToken(activity.intent.getStringExtra(KomgaSplitResume.EXTRA))
            splitResumePage = if (openingHalf == null) null else chapter.pages?.getOrNull(chapter.requestedPage)
        }
        adapter.setChapters(chapters, forceTransition)

        // Layout the pager once a chapter is being set
        if (pager.isGone) {
            logcat { "Pager first layout" }
            val pages = chapters.currChapter.pages ?: return
            moveToPage(pages[min(chapters.currChapter.requestedPage, pages.lastIndex)])
            pager.isVisible = true
        }

        pager.addOnPageChangeListener(pagerListener)
        // Manually call onPageChange to update the UI
        onPageChange(pager.currentItem)
    }

    /**
     * Tells this viewer to move to the given [page].
     */
    override fun moveToPage(page: ReaderPage) {
        tapTarget = null
        pendingPrevious = null
        displayedSplitAnchor = null
        val position = adapter.joinedItems.indexOfFirst { it.first == page || it.second == page }
        if (position != -1) {
            adapter.requestPage(page)
            val currentPosition = pager.currentItem
            // A distant resume jump can move the old holder out of the viewport
            // before onPageSelected. Snapshot it while still visible, only for
            // uncached jumps or a preview missing the requested page.
            val previous = currentPage as? ReaderPage
            if (previous != null && previous.chapter === page.chapter && page.chapter.pageLoader is KomgaPageLoader &&
                abs(position - currentPosition) > 1 && showsPage(previous) &&
                getPageHolder(page)?.waitingForRequestedSecond != false
            ) {
                holdDisplayedPage(
                    previous,
                    page,
                    fromWindow = !uiPreferences.isEinkModeActive && !activity.isScrollingThroughPages &&
                        !activity.viewModel.state.value.menuVisible,
                )
            }
            pager.setCurrentItem(position, !uiPreferences.isEinkModeActive)
            // manually call onPageChange since ViewPager listener is not triggered in this case
            if (currentPosition == position) {
                onPageChange(position)
                // Jumping back to the first page of the same pair can release its waiting preview.
                if (previous === currentPage && (pendingTiming != null || isHoldingPage)) {
                    getPageHolder(page)?.takeIf { it.displayReady }?.let(::onDisplayStateChanged)
                }
            } else {
                // Call this since with double shift onPageChange wont get called (it shouldn't)
                // Instead just update the page count in ui
                val joinedItem = adapter.joinedItems.firstOrNull { it.first == page || it.second == page }
                activity.onPageSelected(
                    joinedItem?.first as? ReaderPage ?: page,
                    joinedItem?.second as? ReaderPage,
                )
            }
        } else {
            logcat { "Page $page not found in adapter" }
        }
    }

    /**
     * Moves to the next page.
     */
    open fun moveToNext() {
        moveRight()
    }

    /**
     * Moves to the previous page.
     */
    open fun moveToPrevious() {
        moveLeft()
    }

    /**
     * Moves to the page at the right.
     */
    protected open fun moveRight() {
        if (!preparePageTurn()) return
        if (pager.currentItem != adapter.count - 1) {
            val holder = (currentPage as? ReaderPage)?.let(::getPageHolder)
            if (holder != null && config.navigateToPan && holder.canPanRight()) {
                holder.panRight()
            } else {
                // Komiho: 真正要换页了 → 喂给连点判定（见 EnhanceBurst）。
                EnhanceBurst.onTurn()
                tapTarget = (adapter.joinedItems.getOrNull(pager.currentItem + 1)?.first as? ReaderPage)?.renderIdentity
                if (config.pageSlideAnimationsEnabled && pager.isHorizontalPager) {
                    // Komiho: 点击翻页统一由叠加层播放（平移 / 覆盖同一套时长与缓动）。
                    // 交回 ViewPager 的话时长由它的 Scroller 决定，而这个 fork 换不掉 Scroller。
                    pageFlip.startTapFlip(1)
                } else {
                    pager.setCurrentItem(pager.currentItem + 1, config.pageSlideAnimationsEnabled)
                }
            }
        }
    }

    /**
     * Moves to the page at the left.
     */
    protected open fun moveLeft() {
        if (!preparePageTurn()) return
        if (pager.currentItem != 0) {
            val holder = (currentPage as? ReaderPage)?.let(::getPageHolder)
            if (holder != null && config.navigateToPan && holder.canPanLeft()) {
                holder.panLeft()
            } else {
                // Komiho: 同上 —— 真正要换页了。
                EnhanceBurst.onTurn()
                tapTarget = (adapter.joinedItems.getOrNull(pager.currentItem - 1)?.first as? ReaderPage)?.renderIdentity
                if (config.pageSlideAnimationsEnabled && pager.isHorizontalPager) {
                    // Komiho: 同上。
                    pageFlip.startTapFlip(-1)
                } else {
                    pager.setCurrentItem(pager.currentItem - 1, config.pageSlideAnimationsEnabled)
                }
            }
        }
    }

    /**
     * Moves to the page at the top (or previous).
     */
    protected open fun moveUp() {
        moveToPrevious()
    }

    /**
     * Moves to the page at the bottom (or next).
     */
    protected open fun moveDown() {
        moveToNext()
    }

    /**
     * Resets the adapter in order to recreate all the views. Used when a image configuration is
     * changed.
     */
    private fun refreshAdapter() {
        // Komiho (2026-09-24): 先过指纹门 —— config 里每个 `register()` 订阅时会**首发一次当前值**
        // （`AndroidPreference.changes()` 的 `onStart { emit(…) }`，`distinctUntilChanged` 在赋值之后
        // 挡不住这第一次），刚建好 viewer 时这一批回调不代表设置变了；照着重建会把可见页重新解码 +
        // 增强（请求 memory/disk 双 DISABLED，没有缓存兜底）。指纹相同直接返回。
        val fingerprint = config.imageFingerprint()
        refreshJob?.cancel()
        if (fingerprint == lastImageFingerprint) {
            preparedCache.finishLayoutChange()
            eu.kanade.tachiyomi.diagnostic.DiagLog.d(KOMIHA_REBUILD_TAG, "skip rebuild: image settings unchanged")
            return
        }
        preparedCache.beginLayoutChange()
        // Komiho 诊断：重建会把可见页重新解码一遍（很卡），记下指纹前后值才能知道是哪个设置晚到。
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            KOMIHA_REBUILD_TAG,
            "fingerprint changed: old=${lastImageFingerprint} new=$fingerprint",
        )
        // 合并连续触发：一串真变更并成一次重建，同时避免 preparedCache 被连续清空（清一次就够）。
        refreshJob = scope.launch {
            delay(REFRESH_COALESCE_DELAY_MS)
            if (config.imagePropertyRefreshDeferred) {
                config.onImagePropertyChanged()
                return@launch
            }
            val current = config.imageFingerprint()
            if (current == lastImageFingerprint) {
                preparedCache.finishLayoutChange()
                return@launch
            }
            eu.kanade.tachiyomi.diagnostic.DiagLog.d(KOMIHA_REBUILD_TAG, "rebuild adapter (coalesced)")
            // Komiho: 重建会换掉所有 holder，先收尾翻书会话（同 setChaptersInternal）。
            pageFlip.end()
            config.applySplitPreferences()
            lastImageFingerprint = current
            clearWidePageCache()
            setScanWindow(config.offscreenPageLimit)
            // Rebinding the same page produces neither an open nor a page turn.
            // Reconsider its new decoder as soon as it has drawn the first image.
            scanWindowCheckPending = true
            adapter.refresh()
            val currentItem = pager.currentItem
            pager.adapter = adapter
            pager.setCurrentItem(currentItem, false)
            preparedCache.finishLayoutChange()
        }
    }

    /** A file may become ready between a preference write and its observer callback. */
    internal fun waitForImageSettings(): Boolean {
        if (preparedCache.layoutPending) return true
        if (!config.imagePropertyRefreshDeferred || config.imageFingerprint() == lastImageFingerprint) return false
        preparedCache.beginLayoutChange()
        config.onImagePropertyChanged()
        return true
    }

    override fun deferImagePropertyRefresh() = config.deferImagePropertyRefresh()

    override fun flushImagePropertyRefresh() = config.flushImagePropertyRefresh()

    private val pageKeys = ReaderPageKeys(::moveUp, ::moveDown)

    /**
     * Called from the containing activity when a key [event] is received. It should return true
     * if the event was handled, false otherwise.
     */
    override fun handleKeyEvent(event: KeyEvent): Boolean {
        if (pageKeys.handle(event, config, activity.viewModel.state.value.menuVisible)) return true
        val isUp = event.action == KeyEvent.ACTION_UP
        val ctrlPressed = event.metaState.and(KeyEvent.META_CTRL_ON) > 0

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (isUp) {
                    if (ctrlPressed) moveToNext() else moveRight()
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (isUp) {
                    if (ctrlPressed) moveToPrevious() else moveLeft()
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (isUp) moveDown()
            KeyEvent.KEYCODE_DPAD_UP -> if (isUp) moveUp()
            KeyEvent.KEYCODE_MENU -> if (isUp) activity.toggleMenu()
            else -> return false
        }
        return true
    }

    /**
     * Called from the containing activity when a generic motion [event] is received. It should
     * return true if the event was handled, false otherwise.
     */
    override fun handleGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_CLASS_POINTER != 0) {
            when (event.action) {
                MotionEvent.ACTION_SCROLL -> {
                    if (event.getAxisValue(MotionEvent.AXIS_VSCROLL) < 0.0f) {
                        moveDown()
                    } else {
                        moveUp()
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun clearSplitResume() {
        if (openingHalf == null) return
        openingHalf = null
        splitResumePage = null
    }

    /** A delayed file can reveal that a one-step reverse turn landed on a spread.
     * Follow its insert only until this exact selection draws, changes, or is replaced. */
    private fun previousHalf(): InsertPage? {
        val key = pendingPrevious ?: return null
        val parent = currentPage as? ReaderPage ?: return null
        if (parent !== pendingTiming || adapter.currentChapter !== parent.chapter ||
            preparedCache.layoutPending || preparedCache.key(parent, null) != key || !isCurrentItem(parent to null)
        ) return null
        return insertedHalf(parent)
    }

    private fun completePreviousHalf() {
        if (!isIdle) return
        val second = previousHalf() ?: return
        val index = adapter.joinedItems.indexOfFirst { it.first === second }
        if (index < 0) return
        pendingPrevious = null
        finishingReverse = true
        try {
            pager.setCurrentItem(index, false)
        } finally {
            finishingReverse = false
        }
    }

    fun onPageSplit(currentPage: ReaderPage, identity: Any) {
        activity.runOnUiThread {
            if (!scope.isActive || currentPage.renderIdentity !== identity || !adapter.canSplit(currentPage)) {
                return@runOnUiThread
            }
            // Komiho: 插入页会重排 joinedItems 并重建 holder，进行中的翻书会话必须收尾
            // （同 setChaptersInternal —— 否则会话会攥着一个即将失效的 View）。
            pageFlip.end()
            // Need to insert on UI thread else images will go blank
            val second = InsertPage(currentPage)
            adapter.onPageSplit(currentPage, second)
            if (currentPage === this.currentPage) completePreviousHalf()
            // Restore only the requested, still-selected physical page. A late
            // neighbour, a swipe or a settings change must never move the reader.
            // A first-image failure ends the startup timer, but an in-place retry still
            // belongs to this request until the first draw or an explicit navigation.
            if (currentPage === splitResumePage && isIdle && this.currentPage === currentPage &&
                adapter.currentChapter === currentPage.chapter &&
                currentPage.index == currentPage.chapter.requestedPage &&
                openingHalf != null && openingHalf == KomgaSplitResume.token(second, splitSideFor(this, second))
            ) {
                val index = adapter.joinedItems.indexOfFirst { it.first === second }
                clearSplitResume()
                if (index >= 0) pager.setCurrentItem(index, false)
            }
            checkSplitWindow()
            // A late insert may have just established the second logical neighbour.
            if (preparedCache.retainHalves) prewarmSplitNeighbours()
        }
    }

    // SY -->
    fun setChaptersDoubleShift(chapters: ViewerChapters) {
        setChaptersInternal(chapters)
    }

    fun updateShifting(page: ReaderPage? = null) {
        adapter.pageToShift = page ?: adapter.joinedItems.getOrNull(pager.currentItem)?.first as? ReaderPage
    }

    fun splitDoublePages(currentPage: ReaderPage) {
        if (!config.doublePages || !currentPage.chapter.ownsTurnPage(currentPage) ||
            adapter.joinedItems.none { it.first === currentPage || it.second === currentPage }
        ) return
        // Komiho: 拆跨页会重排 joinedItems（holder 全部重建），会话先收尾，理由同上。
        pageFlip.end()
        // notifyDataSetChanged can briefly select the old numeric slot. Only
        // publish the final physical selection to progress and prefetch.
        val before = adapter.joinedItems.getOrNull(pager.currentItem)
        val waitingPartner = (before?.second as? ReaderPage)?.takeIf {
            pendingTiming != null && before.first === pendingTiming && waitingForRequestedSecond(it, null)
        }
        pager.removeOnPageChangeListener(pagerListener)
        try {
            adapter.splitDoublePages()
        } finally {
            pager.addOnPageChangeListener(pagerListener)
        }
        onPageChange(pager.currentItem, waitingPartner = waitingPartner)
    }

    fun getShiftedPage(): ReaderPage? = adapter.pageToShift

    /**
     * Komiho (2026-10-14): 诊断用 —— 把「当前实际拼装出的跨页」压成 `first-second@item` 一行。
     *
     * 为什么放在这里：`adapter` 是私有的，外部（`ReaderActivity` 的双页对齐日志）读不到
     * `joinedItems`；而双页配对错位时的实机表现就是「屏幕上显示成了相邻的另一跨」，只有把实际
     * 拼装结果打出来才能一眼判定对齐成功与否。**只读、无副作用、不参与任何逻辑。**
     */
    fun currentSpreadForLog(): String {
        val item = adapter.joinedItems.getOrNull(pager.currentItem)
        val first = (item?.first as? ReaderPage)?.index ?: -1
        val second = (item?.second as? ReaderPage)?.index ?: -1
        return "$first-$second@${pager.currentItem}"
    }
    // SY <--
}

/**
 * Komiho 诊断（临时，排查完可删）：记录预载路径的每一次决策，用来回答
 * 「为什么预载从来没有产出过增强结果」。release 下 logcat() 的 DEBUG 会被
 * XLog 的 WARN 级别吞掉，所以这里直接用 android.util.Log。
 */
private fun prewarmLog(msg: String) = eu.kanade.tachiyomi.diagnostic.DiagLog.d("Waifu2xPrewarm", msg)

/** Komiho 诊断：适配器重建日志（webtoon 侧同名 tag，便于一起 grep）。 */
private const val KOMIHA_REBUILD_TAG = "Waifu2xRebuild"

/** Komiho: 适配器重建的合并窗口 —— 把同一批 register 首发回调并成一次重建。 */
private const val REFRESH_COALESCE_DELAY_MS = 120L

/** Komiho: 宽页居中留白结果的缓存上限（处理后的图片字节，约 24MB）。 */
private const val MAX_WIDE_PAGE_CACHE_BYTES = 24 * 1024 * 1024
