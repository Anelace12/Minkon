package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.LayoutInflater
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import eu.kanade.presentation.util.formattedMessage
import mihon.core.common.archive.ArchivePasswordException
import eu.kanade.tachiyomi.util.pdf.PdfPasswordException
import eu.kanade.tachiyomi.databinding.ReaderErrorBinding
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.KomgaSplitResume
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.loadTarget
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.loader.KomgaTransportException
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.reader.viewer.showPageListError
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import eu.kanade.tachiyomi.util.EnhanceBurst
import eu.kanade.tachiyomi.util.EnhanceTimings
import eu.kanade.tachiyomi.widget.ViewPagerAdapter
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okio.Buffer
import okio.BufferedSource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import kotlin.math.max

/** Komiho 诊断 TAG：预处理 / 预载路径（沿用既有名字，抓取脚本不用改）。 */
private const val KOMIHA_PREFETCH_TAG = "Waifu2xPrefetch"

/** 双页合并前，等第二页进入终态的最长时间（超时就按现状渲染，不卡住页面）。 */
private const val PAIR_SETTLE_TIMEOUT_MS = 3000L

internal fun PagerPreparedCache.PageKey.needsSpreadRebuild(first: ReaderPage, partner: ReaderPage?): Boolean =
    partner != null && matches(first, partner) && (first.fullPage || partner.fullPage)

/** 页面是否已进入终态（就绪或失败）—— 双页合并必须等到这一步。 */
private fun Page.State.isSettled(): Boolean = this is Page.State.Ready || this is Page.State.Error

/**
 * View of the ViewPager that contains a page of a chapter.
 */
@SuppressLint("ViewConstructor")
class PagerPageHolder(
    readerThemedContext: Context,
    val viewer: PagerViewer,
    val page: ReaderPage,
    private var extraPage: ReaderPage? = null,
) : ReaderPageImageView(readerThemedContext), ViewPagerAdapter.PositionableView {

    /**
     * Item that identifies this view. Needed by the adapter to not recreate views.
     */
    override val item
        get() = page to extraPage

    // The same (page, null) can mean a half in portrait and a whole spread in landscape.
    internal val splitLayout = viewer.config.dualPageSplitActive && !viewer.config.dualPageRotateToFit

    /**
     * Loading progress bar to indicate the current progress.
     */
    private var progressIndicator: ReaderProgressIndicator? = null
    private var progressDeferred = false

    /**
     * Error layout to show when the image fails to load.
     */
    private var errorLayout: ReaderErrorBinding? = null
    private val failures = SpreadErrors()

    private val scope = MainScope()

    /**
     * Job for loading the page and processing changes to the page's status.
     */
    private var loadJob: Job? = null

    /**
     * Job for loading the page.
     */
    private var extraLoadJob: Job? = null

    /** Komiho 诊断：本 holder 已执行过几次 setImage（用于识别重复增强）。 */
    private var setImageCount = 0

    /**
     * Komiho P1（双页性能）：本 holder 的两条加载任务（page / extraPage）都会在各自页面 Ready 时
     * 调 [setImage]，双页模式下会把整条流水线跑两遍（实测同一跨页算两次、各 ≈2.5s）。
     * 用互斥 + [renderedKey]「同一对页只渲染一次」把它收敛成一份。
     */
    private val renderMutex = Mutex()

    /** 已经渲染完成的 (page, extraPage)；null = 还没渲染过。 */
    private var renderedKey: PagerPreparedCache.PageKey? = null
    // The view can report an image synchronously or after a page list recovery.
    private var decodingKey: PagerPreparedCache.PageKey? = null
    private var displayedKey: PagerPreparedCache.PageKey? = null
    private var displayedSecond: ReaderPage? = null
    private var decodedSecond: ReaderPage? = null

    /** 渲染 [renderedKey] 时的增强档位 —— 档位变了要允许重跑（否则改设置后这一页不刷新）。 */
    private var renderedEnhancementMode = -1

    /**
     * Komiho (2026-09-19): 渲染 [renderedKey] 时的「影响像素的设置」指纹
     * （[ReaderPreferences.enhancementCacheKey]）。空串 = 还没渲染过。
     *
     * 只比档位不够：换 AI 模型时档位仍是 5，同一对页会被判成「已渲染」直接跳过 ——
     * 表现就是改完设置要退出重进或一直划动才生效。
     */
    private var renderedEnhancementKey = ""

    internal var decodedHalf: ImageUtil.Side? = null
        private set

    // Komiho (2026-10-13): 停顿补算（快速翻页被抢占打断的页，停在此页时补超一次）。
    // currentImageEnhanced 定义在 ReaderPageImageView（预解码位图路径与现场解码路径共用）。

    /** 补算重发解码请求用的源（仅未增强时保留；内存 Buffer，零网络）。 */
    private var appliedSource: BufferedSource? = null

    /** 当前屏上图是否动图（动图不进增强链，不补算）。 */
    private var appliedAnimated = false

    /** 补算请求在飞标记——防止停顿回调与迟到回调叠加重复发。 */
    private var reEnhanceInFlight = false

    /**
     * Komiho (2026-10-25): 本 holder 连续补算次数。
     *
     * 引擎整页失败（例如 CPU 兜底后仍未出 AI 结果）时，补算会被反复重新登记，
     * 形成「渲染 → 失败 → 400ms 后再渲染」的循环。这里封顶，成功后清零。
     */
    private var reEnhanceAttempts = 0
    private val maxReEnhanceAttempts = 3

    /**
     * 迟到补算延迟（ms）。
     *
     * Komiho (2026-10-25)：400 → **150**。连点期间增强被整段跳过（见 [EnhanceBurst]），
     * 停稳后要尽快把当前页补上；原生那边置 abort 标志到真正退出只隔一两个 tile，
     * 150ms 足够，再等 400ms 只会让用户多看着原图 0.25s。
     */
    private val reEnhanceDelayMs = 150L

    private val pendingReEnhance = Runnable { maybeReEnhance("late") }

    init {
        // Komiho 诊断：记录 holder 实例身份 —— 用于判断「同一页被增强两次」是
        // 两个 holder 实例各算一次，还是同一个 holder 被调了两次 setImage。
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            "Waifu2xHolder",
            "CREATE page=${page.index} extra=${extraPage?.index ?: -1} id=${System.identityHashCode(this)}",
        )
        // Komiho (2026-10-13): 现场解码完成回执 —— 记录增强结果；未增强且被打断、
        // 用户就停在这一页时，安排一次迟到补算（停顿回调到达时 abort 可能还没发生）。
        onDecodeCompleted = { enhanced, aborted -> handleDecodeCompleted(enhanced, aborted) }
        loadJob = scope.launch { loadPageAndProcessStatus(page) }
        extraLoadJob = extraPage?.let { other -> scope.launch { loadPageAndProcessStatus(other) } }
    }

    /**
     * Komiho (2026-10-13): 现场解码完成。记录本次屏上图是否真增强；未增强且被抢占打断、
     * 且用户仍停在这一页时，延迟 [reEnhanceDelayMs] 安排补算（届时复核仍是当前页）。
     */
    private fun handleDecodeCompleted(enhanced: Boolean, aborted: Boolean) {
        currentImageEnhanced = enhanced
        reEnhanceInFlight = false
        if (enhanced) {
            reEnhanceAttempts = 0
            appliedSource = null
            removeCallbacks(pendingReEnhance)
            return
        }
        if (aborted && viewer.isCurrentItem(item)) {
            removeCallbacks(pendingReEnhance)
            postDelayed(pendingReEnhance, reEnhanceDelayMs)
        }
    }

    /**
     * Komiho (2026-10-13): 停顿补算——当前屏上图是「被抢占打断的未增强图」时，
     * 重跑一次解码 + 增强（reader 页请求缓存全 DISABLED，重发即真重算；源走内存
     * Buffer，零网络）。触发点：ViewPager 停顿回调（settle）与迟到回调（late）。
     *
     * 闸门（缺一不可）：
     * - 增强开着（mode != 0 或降噪开着）、非动图、非 skipEnhance 页；
     * - [EnhanceTimings.hasInterrupted] 为真——只有**真被抢占过**的页才有这份登记（尺寸门 /
     *   HARDWARE / 引擎失败等永久跳过不会登记），且真正动手时消费掉，天然防循环；
     * - 仍是当前页（快速翻页时只为停下的那一页补算，不形成重试风暴）；
     * - 没有已在飞的补算。
     */
    private fun maybeReEnhance(reason: String) {
        if (decodingKey?.matches(page, extraPage) != true) return
        if (currentImageEnhanced || reEnhanceInFlight) return
        if (reEnhanceAttempts >= maxReEnhanceAttempts) return
        val src = appliedSource ?: return
        if (appliedAnimated) return
        if (page?.skipEnhance == true) return
        val preferences = Injekt.get<ReaderPreferences>()
        if (preferences.enhancementMode.get() == 0 && preferences.denoiseLevel.get() == 0) return
        // Komiho (2026-10-25): 还在连点 —— 等它停，别在这儿发起必然被打断的推理。
        // 每轮重排 150ms，连点结束后自然落到下面的正常流程（不消耗补算次数）。
        if (EnhanceBurst.isBursting) {
            removeCallbacks(pendingReEnhance)
            postDelayed(pendingReEnhance, reEnhanceDelayMs)
            return
        }
        // Komiho (2026-10-25): 刚离开连点 —— 顺手补一次邻居预热。
        // 预热只在换页时触发，连点期间被挡掉后如果用户就此停下、不再翻页，邻居会一直是冷的。
        // （viewer 内部有 1s 节流，多个 holder 同时回调也不会重复。）
        viewer.onBurstSettled()
        // Komiho (2026-10-16): 闸门换成**应用层**的「本页被抢占过」登记（由 MihonSyEnhancer 在
        // 抢占当场写入、按页保留）。原来查的是原生 `Waifu2x.wasAborted()` —— 那个槽位只有一个，
        // 下一次推理一起步就被清成 -1，而这里是几百毫秒后才回头看，实测必为 false ⇒ 这条兜底
        // 从未生效（issue #8 日志里 `Waifu2xReEnhance` 出现 0 次）。
        // 消费放在**其余闸门都通过之后**：否则一次「不满足条件」的检查就把标记吃掉，
        // 之后真需要补算时反倒读不到了。
        if (!EnhanceTimings.hasInterrupted(page.index)) return
        if (!viewer.isCurrentItem(item)) return
        EnhanceTimings.takeInterrupted(page.index)
        reEnhanceInFlight = true
        reEnhanceAttempts++
        // 作废预处理缓存里那份未增强位图 + 放行 already-rendered 守卫：否则回翻再命中
        // 还是原图，状态重发也被守卫挡掉。缓存删除后本 holder 持有的源是唯一引用。
        val key = viewer.preparedCache.key(page, extraPage)
        viewer.preparedCache.remove(key)
        renderedKey = null
        // Komiho (2026-10-25): 给这次补算开放行窗口 —— 否则它会被连点判定挡在门外
        // （停稳到真正发起补算之间可能只有 150ms，仍在 burst 窗口内）。
        EnhanceBurst.openResumeWindow()
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            "Waifu2xReEnhance",
            "page=${page.index} reason=$reason id=${System.identityHashCode(this)}",
        )
        setImage(src.peek(), appliedAnimated, viewerImageConfig(), page?.skipEnhance ?: false)
    }

    /**
     * Komiho (2026-10-13): ViewPager 停顿回调 = 「翻页停止」。除既有的 landscapeZoom 外，
     * 若当前屏上图是被抢占打断的未增强图，补算一次（issue：快速翻页后停在此页停在原图）。
     */
    override fun onPageSelected(forward: Boolean) {
        super.onPageSelected(forward)
        if (progressDeferred && !viewer.pageProgressCovered && !displayReady && !displayFailed) {
            showPageProgress()
            val target = page.loadTarget
            if (target.status == Page.State.DownloadImage) progressIndicator?.setProgress(target.progress)
        }
        maybeReEnhance("settle")
    }

    /**
     * Called when this view is detached from the window. Unsubscribes any active subscription.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onDetachedFromWindow() {
        viewer.activity.viewModel.onPageInvalidated(page)
        super.onDetachedFromWindow()
        // Komiho 诊断：holder 何时被回收（与 CREATE 配对即可看出是否同页多实例并存）。
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            "Waifu2xHolder",
            "DETACH page=${page.index} id=${System.identityHashCode(this)}",
        )
        loadJob?.cancel()
        loadJob = null
        extraLoadJob?.cancel()
        extraLoadJob = null
        // Komiho (2026-10-13): 离屏即取消待执行的补算——补算只为「停下来的那一页」服务。
        removeCallbacks(pendingReEnhance)
    }

    /** Permanent discard, including a holder prepared but never attached to the window. */
    internal fun release() {
        scope.cancel()
        removeCallbacks(pendingReEnhance)
        appliedSource = null
        releaseFinishedTiles()
    }

    private fun showPageProgress() {
        progressDeferred = false
        if (progressIndicator == null) {
            progressIndicator = ReaderProgressIndicator(context)
            addView(progressIndicator)
        }
        progressIndicator?.show()
    }

    /**
     * Loads the page and processes changes to the page's status.
     *
     * Returns immediately if the page has no PageLoader.
     * Otherwise, this function does not return. It will continue to process status changes until
     * the Job is cancelled.
     */
    private suspend fun loadPageAndProcessStatus(slot: ReaderPage) {
        val physicalPage = slot.loadTarget
        val loader = physicalPage.chapter.pageLoader ?: return
        supervisorScope {
            launchIO {
                loader.loadPage(physicalPage)
            }
            physicalPage.displayStatus(loader).collectLatest { state ->
                if (slot !== page && slot !== extraPage) return@collectLatest
                if (state !is Page.State.Error) {
                    val previous = failures.current
                    failures.clear(physicalPage)
                    val remaining = failures.current
                    if (remaining != null) {
                        if (previous != remaining) {
                            showErrorLayout(remaining)
                            viewer.onDisplayStateChanged(this@PagerPageHolder)
                        }
                        return@collectLatest
                    }
                    if (previous != null) {
                        displayFailed = false
                        viewer.onDisplayLoading(this@PagerPageHolder, physicalPage)
                    }
                }
                when (state) {
                    Page.State.Queue, Page.State.LoadPage, Page.State.DownloadImage -> {
                        removeErrorLayout()
                        if (loader is KomgaPageLoader && extraPage == null && viewer.deferPageProgress(item)) {
                            progressDeferred = true
                            progressIndicator?.hide()
                        } else {
                            showPageProgress()
                        }
                        if (state == Page.State.DownloadImage) {
                            physicalPage.progressFlow.collect { value -> progressIndicator?.setProgress(value) }
                        }
                    }
                    Page.State.Ready -> viewer.preparedCache.renderWhenSettled { setImage() }
                    is Page.State.Error -> setError(state.error, physicalPage)
                }
            }
        }
    }

    /**
     * Called when the page is ready.
     *
     * Komiho P1（双页性能）：本 holder 有**两条**加载任务（page / extraPage），各自在所属页面
     * Ready 时进来一次 —— 单页模式只有一条（extraPage 为空时另一条直接退出），但**双页模式下
     * 两条都会跑到这里**，于是「合并 + 解码 + 增强」整条流水线被完整执行两遍。真机实测
     * （2026-09-17）：同一跨页被算两次、各 ≈2.5s，第二次还排在第一次后面等锁 ≈2.45s，
     * 用户实际要等 ≈5.0s；单页对照只有 1 次 ≈1.4s。
     * ⇒ 用「[renderMutex] 互斥 + [renderedKey] 同一对页只渲染一次」收敛成一份。
     */
    private suspend fun setImage() {
        renderMutex.withLock {
            if (viewer.waitForImageSettings()) return@withLock
            val key = viewer.preparedCache.key(page, extraPage)
            val preferences = Injekt.get<ReaderPreferences>()
            val enhancementMode = preferences.enhancementMode.get()
            // Komiho: 档位之外还要比「影响像素的设置」指纹，否则换模型 / 换倍率 / 改裁边都
            // 会被判成「这一对页已渲染」而跳过（见 renderedEnhancementKey 的说明）。
            val enhancementKey = preferences.enhancementCacheKey()
            fun settingsChanged(preparedWith: String = enhancementKey): Boolean {
                if (key != viewer.preparedCache.key(page, extraPage)) return true
                if (preparedWith == enhancementKey && enhancementKey == preferences.enhancementCacheKey()) return false
                // Preference.get() may see a new value before the main-thread observer.
                // Ensure this Ready cannot be lost even if the user immediately reverts it.
                viewer.preparedCache.beginLayoutChange()
                viewer.config.onImagePropertyChanged()
                return true
            }
            if (renderedKey == key && renderedEnhancementMode == enhancementMode &&
                renderedEnhancementKey == enhancementKey
            ) {
                // 同一对页已经渲染过（另一条 load 任务或状态重发）→ 直接退出，不再烧一次 GPU。
                // 放在最前面：省掉下面的等待与整条流水线。
                eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                    KOMIHA_PREFETCH_TAG,
                    "page=${page.index} skip reason=already-rendered extra=${extraPage?.index ?: -1}",
                )
                return@withLock
            }

            // 双页：先等第二页也进入终态，否则会拿「只有一半」的输入去合并，并把那个结果
            // 当成这一对页的结果缓存下来（配合上面的「只渲染一次」会把半页固化）。
            awaitPairSettled()
            if (failures.current != null || page.loadTarget.status != Page.State.Ready || extraPage?.status is Page.State.Error) {
                return@withLock
            }
            // A timed-out second page may be displayed later. Only cache this preview as a single page.
            val availableSecond = extraPage?.takeIf { it.status == Page.State.Ready }
            if (key != viewer.preparedCache.key(page, extraPage)) return@withLock
            val preparedKey = if (availableSecond === extraPage) key else key.copy(second = null)

            // Komiho P3：可见页优先 —— 若上一份流水线是别的页（可能还在 GPU 上跑），把它打断，
            // 把引擎让给当前页（详见 PagerViewer.onPrepareStart）。
            viewer.onPrepareStart(pageIndex = page.index, visible = viewer.isCurrentItem(item))

            if (extraPage == null) {
                progressIndicator?.setProgress(0)
            } else {
                progressIndicator?.setProgress(95)
            }

            // SY（A+B+C，Page 流畅度优化）：
            // 1) 命中预处理缓存（预热/上次离开时算好的整图+标志+可能的增强预解码位图）→ 直接应用；
            // 2) 未命中走纯管线（PagerPagePreparer，无副作用）并把结果入缓存（B: 回翻/重建复用）；
            // 3) C 方案：副作用分支（双页分割 onPageSplit / 合并 splitDoublePages）不再整体放弃——
            //    纯管线缓存「通用预处理」（流物化+嗅探，layoutApplied=false），此处补跑布局；
            // 4) 补跑失败才回退完整旧管线 prepareLegacy（从流重新读取）。
            // Komiho 诊断：把页号写到 view 上（供增强日志区分为第几页），并记下是否命中预载结果。
            pageIndex = page.index
            val generation = viewer.preparedCache.generation
            var prepared = viewer.preparedCache.get(preparedKey)
            val prewarmHit = prepared != null
            val cachedHalf = prepared?.decodedHalf != null
            if (prepared == null) {
                // Komiho (2026-10-25): 走单飞准备 —— 若预载正在算同一页，这里**等它的结果**，
                // 而不是再算一遍。否则两次抢同一把原生锁，先到的那次（预载）会被
                // `prewarm-far` 打断，白烧一次推理，这一页还可能落成 skip。
                prepared = viewer.prepareShared(
                    page = page,
                    extraPage = availableSecond,
                    viewHeight = if (height > 0) height else viewer.pager.height,
                )
            }
            if (settingsChanged()) return@withLock
            val input = prepared
            if (prepared != null && !prepared.layoutApplied) {
                if (prepared.splitSide != null && prepared.splitSide != key.side) return@withLock
                prepared = applyLegacyLayout(prepared, key.first)
            }
            if (prepared == null) {
                try {
                    prepared = prepareLegacy(availableSecond, key.first)
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    withUIContext {
                        if (settingsChanged()) return@withUIContext
                        if (e is PhysicalPageReadException) setError(e.cause, e.physicalPage) else setError(e)
                    }
                    return@withLock
                }
            }
            val result = prepared ?: return@withLock
            if (settingsChanged(result.enhancementKey)) return@withLock
            if (failures.current != null || page.loadTarget.status is Page.State.Error || extraPage?.status is Page.State.Error) return@withLock
            if (result.splitSide != null && result.splitSide != key.side) return@withLock
            result.splitAllocationFailure?.let {
                setError(it)
                return@withLock
            }
            // A cached half may outlive a slot announced by read-ahead. Restore
            // it here if needed, including older results without an announcement.
            if (result.needsSplitSlot(page)) viewer.onPageSplit(page, key.first)
            // The holder that discovered the wide page may have been discarded before its
            // delayed rebuild. A cached layout must also separate the requested partner.
            if (!result.mergedSecond && preparedKey.needsSpreadRebuild(page, availableSecond)) {
                splitDoublePages(preparedKey)
            }
            viewer.preparedCache.put(preparedKey, result, generation, input, directHit = prewarmHit)

            val displayed = withUIContext {
                if (tryOriginalScan(result, key, preferences)) {
                    pageBackground = result.background
                    removeErrorLayout()
                    return@withUIContext true
                }
                if (result.decodedHalf != null && !viewer.isCurrentItem(item)) awaitSplitViewport()
                // Platform decoding and layout can suspend across a new edition or image setting.
                if (settingsChanged()) return@withUIContext false
                val bitmap = result.decodedBitmap
                decodedHalf = result.decodedHalf
                // setImage may synchronously call onImageLoaded. A provisional single page
                // or an isolated wide page must never count as the second page of a spread.
                decodingKey = key
                displayedSecond = availableSecond.takeIf { result.mergedSecond }
                val visible = viewer.isCurrentItem(item)
                // Komiho 诊断：预载到底有没有省下等待。
                // usedPreDecoded=true 表示直接命中预解码位图（零等待）；false 表示要走现场解码+增强。
                // count>1 = 同一 holder 被调了不止一次（P1 修复后不该再出现）；
                // visible = 这次渲染的是不是当前显示页（P3 判据）。
                // ⚠️ 这里的 `this` 是 withUIContext 的 CoroutineScope，**不是 holder**，
                // 别拿它当 holder id（会得出「同一页有两个 holder」的错误结论）。
                eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                    KOMIHA_PREFETCH_TAG,
                    "page=${page.index} prewarmHit=$prewarmHit usedPreDecoded=${bitmap != null} " +
                        "enhanceMs=${result.enhanceElapsedMillis} visible=$visible " +
                        "count=${++setImageCount}",
                )
                if (result.splitRegion != null) {
                    appliedSource = null
                    appliedAnimated = false
                    setImageRegion(result.source, result.splitRegion, viewerImageConfig())
                } else if (bitmap != null && !bitmap.isRecycled) {
                    if (result.decodedHalf != null) {
                        logSplit {
                            "splitBind=true side=${result.decodedHalf} cached=$cachedHalf ahead=${result.decodedAhead}"
                        }
                    }
                    // 增强预解码已完成：直接走 bitmap 路径（与旧增强成功路径等价）
                    setImage(
                        android.graphics.drawable.BitmapDrawable(resources, bitmap),
                        viewerImageConfig(),
                    )
                    // Komiho (2026-10-25): 这里必须自己解除「补算在飞」标记。
                    // 这条路径**不走 Coil 回调** ⇒ `handleDecodeCompleted` 永远不会被调，
                    // 而它是唯一清除点。补算落到这条分支后标记会永久为 true，
                    // 该页此后 `maybeReEnhance` 一律早退 —— 表现就是「快速连点后停在
                    // 未增强页上，那一页再也不会自己变清晰」。
                    reEnhanceInFlight = false
                    // Komiho (2026-10-13): 登记本次屏上图是否真增强。未增强（被抢占打断）时
                    // 保留源，停顿后由 maybeReEnhance 补算一次。
                    currentImageEnhanced = result.enhanced
                    if (result.enhanced) reEnhanceAttempts = 0
                    appliedAnimated = result.isAnimated
                    appliedSource = if (result.enhanced) null else result.source
                    // Komiho (2026-10-16): 预解码路径也要安排补算。这条路径**不走 Coil 回调**，
                    // `handleDecodeCompleted` 永远不会被调，所以「迟到的复核」以前只对现场解码路径
                    // 生效 —— 预解码降级图一旦渲染就没人再管，这正是 issue #8 里「翻回还是原图，
                    // 只有退出重进才恢复」的一半原因。命中可重试的降级图（被抢占、且没进缓存）时
                    // 也排一次，到时仍复核「是不是当前页」。
                    if (result.retryable && viewer.isCurrentItem(item)) {
                        removeCallbacks(pendingReEnhance)
                        postDelayed(pendingReEnhance, reEnhanceDelayMs)
                    }
                    // SY: 预解码路径补发增强角标（现场解码路径由 SSIV 的 Coil 回调触发）
                    // Komiho: enhanceElapsedMillis = -1 表示这份预处理**没有做过增强**（尺寸门 /
                    // 已解到位图等），角标要显示 SKIP 而不是 CPU OK。这条路径不走 Coil 解码，
                    // 因此顺手把 skip 标记消费掉，避免陈旧标记残留、误标后续同号页。
                    val enhancementSkipped = result.enhanceElapsedMillis < 0 ||
                        EnhanceTimings.takeSkipped(pageIndex)
                    showEnhancementOutcome(
                        success = !enhancementSkipped,
                        elapsedMillis = result.enhanceElapsedMillis,
                        output = "${bitmap.width}×${bitmap.height}",
                    )
                } else {
                    // Komiho (2026-10-13): 现场解码路径——先保留源（未增强时补算要用），
                    // 增强结果由 onDecodeCompleted 回执后置位（成功则顺手释放源）。
                    appliedAnimated = result.isAnimated
                    appliedSource = result.source
                    // Keep Buffer-backed pages on the provider path. A peek wrapper
                    // would force an extra readByteArray on the UI thread.
                    val source = result.source
                    setImage(
                        if (source is Buffer) source.clone() else source.peek(),
                        result.isAnimated,
                        viewerImageConfig(),
                        page.skipEnhance,
                    )
                }
                if (!result.isAnimated) {
                    pageBackground = result.background
                }
                removeErrorLayout()
                true
            }
            if (!displayed) return@withLock

            // 真的把图交出去之后才记「这一对页已渲染」；上面的 setError 分支是非局部 return，
            // 不会走到这里 ⇒ 失败后仍可重来。
            renderedKey = key.takeIf { preparedKey == key && failures.current == null }
            renderedEnhancementMode = result.enhancementMode
            renderedEnhancementKey = result.enhancementKey
        }
    }

    /** Decode directly for this holder, never into the shared three-page LRU.
     * A failed attempt leaves the original compressed data intact for SSIV. */
    private suspend fun tryOriginalScan(
        result: PagerPreparedPage,
        key: PagerPreparedCache.PageKey,
        preferences: ReaderPreferences,
    ): Boolean {
        if (result.decodedBitmap != null || result.splitRegion != null || result.isAnimated ||
            result.mergedSecond || extraPage != null || page is InsertPage || page.hasSplitPage ||
            page.chapter.pageLoader !is KomgaPageLoader
        ) return false
        val source = result.source as? Buffer ?: return false
        val scan = originalScanHeader(source) ?: return false
        val metrics = resources.displayMetrics
        val fits = scan.fits(
            width.takeIf { it > 0 } ?: viewer.pager.width,
            height.takeIf { it > 0 } ?: viewer.pager.height,
            (metrics.xdpi + metrics.ydpi) / 2f,
            ImageUtil.hardwareBitmapThreshold,
        )
        if (!fits) return false
        val lifecycle = viewer.activity.lifecycle
        fun foreground() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        fun current() = page.isInteriorSingleScan() && key == viewer.preparedCache.key(page, extraPage) &&
            page.status == Page.State.Ready &&
            result.enhancementKey == preferences.enhancementCacheKey() && viewer.allowsOriginalScan()
        while (true) {
            if (!foreground()) {
                val state = lifecycle.currentStateFlow.first {
                    it == Lifecycle.State.DESTROYED || it.isAtLeast(Lifecycle.State.STARTED)
                }
                if (state == Lifecycle.State.DESTROYED) throw CancellationException()
            }
            if (!current()) return false
            val shown = offerOriginalScan(decode = { scan.decode(context, source) }) { bitmap ->
                if (!foreground() || !current()) return@offerOriginalScan false
                decodingKey = key
                displayedSecond = null
                appliedAnimated = false
                appliedSource = null
                setOriginalScan(bitmap, viewerImageConfig())
            }
            // Home during a blocking decode discards its output. The retained
            // holder may retry on return, unless detached or replaced meanwhile.
            if (shown || foreground()) return shown
        }
    }

    /**
     * 双页：等「第二页」也进入终态（Ready / Error）再开始合并。
     * 超时（[PAIR_SETTLE_TIMEOUT_MS]）就照常继续 —— 宁可先出半页，也不要把整页卡住不显示。
     */
    private suspend fun awaitPairSettled() {
        val second = extraPage ?: return
        val settled = withTimeoutOrNull(PAIR_SETTLE_TIMEOUT_MS) {
            page.statusFlow.first { it.isSettled() }
            second.statusFlow.first { it.isSettled() }
            true
        }
        if (settled == null) {
            eu.kanade.tachiyomi.diagnostic.DiagLog.w(
                KOMIHA_PREFETCH_TAG,
                "page=${page.index} pair settle timeout extra=${second.index}; 按现状继续",
            )
        }
    }

    private fun viewerImageConfig() = Config(
        zoomDuration = viewer.config.doubleTapAnimDuration,
        minimumScaleType = viewer.config.imageScaleType,
        cropBorders = viewer.config.imageCropBorders,
        cropBordersAggressive = viewer.config.imageCropBordersAggressive,
        zoomStartPosition = viewer.config.imageZoomType,
        landscapeZoom = viewer.config.landscapeZoom,
        // Komiho: 关掉后双击不再放大，点击翻页才能「抬手即启动」（见 Pager.tapImmediate）。
        doubleTapZoom = viewer.config.pagedDoubleTapZoom,
        holdWhileLoading = page.chapter.pageLoader is KomgaPageLoader,
    )

    /** A failed or cancelled producer may have left its waiter without even the source bytes. */
    private suspend fun prepareLegacy(second: ReaderPage?, identity: Any): PagerPreparedPage = withIOContext {
        val preferences = Injekt.get<ReaderPreferences>()
        val enhancementKey = preferences.enhancementCacheKey()
        val enhancementMode = preferences.enhancementMode.get()
        val splitImage = KomgaSplitResume.imageToIdentify(page, viewer.splitResumePage)
        val source = readPhysicalPage(page)
        KomgaSplitResume.identify(splitImage, source)
        val layout = when {
            !viewer.config.dualPageSplitActive -> layoutPage(source, identity) { second?.let(::readPhysicalPage) }
            viewer.config.dualPageRotateToFit -> PageLayout(rotateDualPage(source))
            page !is InsertPage && !ImageUtil.isWideImage(source) -> PageLayout(source)
            else -> {
                // Preserve the tiled JPEG path even when the original job was cancelled.
                PagerPagePreparer.prepareSplit(viewer, page, source, enhancementMode, enhancementKey)?.let {
                    return@withIOContext it
                }
                PageLayout(splitInHalf(source), splitSide = splitSideFor(viewer, page))
            }
        }
        val isAnimated = ImageUtil.isAnimatedAndSupported(layout.source)
        PagerPreparedPage(
            source = layout.source,
            mergedSecond = layout.mergedSecond,
            splitSide = layout.splitSide,
            source2 = null,
            isAnimated = isAnimated,
            background = if (isAnimated) null else {
                ImageUtil.pageBackground(context, layout.source, viewer.config.automaticBackground)
            },
            decodedBitmap = null,
            enhancementMode = enhancementMode,
            cropBorders = viewer.config.imageCropBorders,
            enhancementKey = enhancementKey,
            enhanceElapsedMillis = -1L,
            layoutApplied = true,
        )
    }

    private class PhysicalPageReadException(val physicalPage: ReaderPage, cause: Exception) : Exception(cause)

    private fun readPhysicalPage(physicalPage: ReaderPage): Buffer = try {
        requireNotNull(physicalPage.stream) { "Missing page stream" }.invoke().use { Buffer().readFrom(it) }
    } catch (cancelled: kotlin.coroutines.cancellation.CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        throw PhysicalPageReadException(physicalPage, e)
    }

    /**
     * SY（C 方案）：为「通用预处理已完成、布局未应用」（layoutApplied=false）的结果补跑
     * 旧布局管线（双页分割 onPageSplit / 合并 splitDoublePages 等副作用保留在本 holder）。
     * 输入流已物化（免重复 IO），失败返回 null，由调用方回退完整 prepareLegacy。
     */
    private suspend fun applyLegacyLayout(raw: PagerPreparedPage, identity: Any): PagerPreparedPage? {
        return try {
            // A deferred split is a known wide page. Register its second slot before
            // decoding so a quick turn can already select it. Keep the stream intact
            // for the existing split path if region decoding is unavailable.
            val split = raw.splitSide != null
            if (split) {
                if (raw.needsSplitSlot(page)) viewer.onPageSplit(page, identity)
                withIOContext {
                    PagerPagePreparer.prepareSplit(viewer, page, raw.source, raw.enhancementMode, raw.enhancementKey)
                }?.let { return it }
            }
            val layout = withIOContext {
                if (split) {
                    PageLayout(splitInHalf(raw.source), splitSide = raw.splitSide)
                } else {
                    layoutPage(raw.source, identity) { raw.source2 }
                }
            }
            val itemSource = layout.source
            val isAnimated = ImageUtil.isAnimatedAndSupported(itemSource)
            val background = if (!isAnimated) {
                ImageUtil.pageBackground(context, itemSource, viewer.config.automaticBackground)
            } else {
                null
            }
            PagerPreparedPage(
                source = itemSource,
                mergedSecond = layout.mergedSecond,
                splitSide = layout.splitSide,
                source2 = null,
                isAnimated = isAnimated,
                background = background,
                decodedBitmap = null,
                enhancementMode = raw.enhancementMode,
                cropBorders = viewer.config.imageCropBorders,
                enhancementKey = raw.enhancementKey,
                enhanceElapsedMillis = -1L,
                layoutApplied = true,
            )
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR) { "pager applyLegacyLayout fallback error=${e.javaClass.simpleName}" }
            null
        }
    }

    private fun rotateDualPage(imageSource: BufferedSource): BufferedSource {
        val isDoublePage = ImageUtil.isWideImage(imageSource)
        return if (isDoublePage) {
            val rotation = if (viewer.config.dualPageRotateToFitInvert) -90f else 90f
            ImageUtil.rotateImage(imageSource, rotation)
        } else {
            imageSource
        }
    }

    private data class PageLayout(
        val source: BufferedSource,
        val mergedSecond: Boolean = false,
        val splitSide: ImageUtil.Side? = null,
    )

    private inline fun layoutPage(imageSource: BufferedSource, identity: Any, second: () -> BufferedSource?): PageLayout {
        val imageSource2 = second()
        // Handle adding a center margin to wide images if requested
        if (imageSource2 == null) {
            return PageLayout(handleWideImage(imageSource, identity))
        }

        if (page.fullPage) return PageLayout(imageSource)
        // Check both headers before allocating either full bitmap. An unpaired
        // spread goes straight to the normal display decoder. Keep the decoded
        // dimension check below for formats without readable header bounds.
        if (ImageUtil.isAnimatedAndSupported(imageSource) || ImageUtil.isWideImage(imageSource)) {
            page.fullPage = true
            return PageLayout(imageSource)
        } else if (ImageUtil.isAnimatedAndSupported(imageSource2) || ImageUtil.isWideImage(imageSource2)) {
            page.isolatedPage = true
            extraPage?.fullPage = true
            return PageLayout(imageSource)
        }

        val imageBitmap = decodeImage(imageSource)
        if (imageBitmap == null) {
            imageSource2.close()
            page.fullPage = true
            logcat(LogPriority.ERROR) { "Cannot combine pages" }
            return PageLayout(imageSource)
        }

        scope.launch { progressIndicator?.setProgress(96) }
        if (imageBitmap.height < imageBitmap.width) {
            imageSource2.close()
            page.fullPage = true
            return PageLayout(imageSource)
        }

        val imageBitmap2 = decodeImage(imageSource2)
        if (imageBitmap2 == null) {
            imageSource2.close()
            extraPage?.fullPage = true
            page.isolatedPage = true
            logcat(LogPriority.ERROR) { "Cannot combine pages" }
            return PageLayout(imageSource)
        }

        scope.launch { progressIndicator?.setProgress(97) }
        if (imageBitmap2.height < imageBitmap2.width) {
            imageSource2.close()
            extraPage?.fullPage = true
            page.isolatedPage = true
            return PageLayout(imageSource)
        }

        val isLTR = (viewer !is R2LPagerViewer) xor viewer.config.invertDoublePages
        val centerMargin = calculateCenterMargin(imageBitmap.height, imageBitmap2.height)

        imageSource.close()
        imageSource2.close()

        val merged = ImageUtil.mergeBitmaps(imageBitmap, imageBitmap2, isLTR, centerMargin, viewer.config.pageCanvasColor) {
            updateProgress(it)
        }
        return PageLayout(merged, mergedSecond = true)
    }

    private fun handleWideImage(imageSource: BufferedSource, identity: Any): BufferedSource {
        if (
            ImageUtil.isAnimatedAndSupported(imageSource) ||
            !ImageUtil.isWideImage(imageSource) ||
            viewer.config.centerMarginType and PagerConfig.CenterMarginType.WIDE_PAGE_CENTER_MARGIN == 0 ||
            viewer.config.imageCropBorders
        ) {
            return imageSource
        }

        // Komiho: 宽页（4:1 的 logo、跨页插图）会被重复 setImage —— 打开、adapter 重建、预载、
        // 翻页各来一次，而补白要「整图解码 + 补边 + 整图重编码」。不缓存的话翻到这张图就是
        // 连着几次几百毫秒的卡。按「页号 + 视图高度」缓存处理结果。
        val cacheKey = PagerViewer.WidePageKey(identity, height, viewer.config.pageCanvasColor)
        viewer.cachedWidePage(cacheKey)?.let { cached ->
            imageSource.close()
            return okio.Buffer().write(cached)
        }

        val startedAt = android.os.SystemClock.uptimeMillis()
        val processed = ImageUtil.addHorizontalCenterMargin(imageSource, height, viewer.config.pageCanvasColor)
        val bytes = runCatching { processed.readByteArray() }.getOrNull()
        if (bytes == null || bytes.isEmpty()) return processed

        viewer.cacheWidePage(cacheKey, bytes)
        eu.kanade.tachiyomi.diagnostic.DiagLog.d(
            "KomihoPageShow",
            "wide-page margin page=${page.index} height=$height " +
                "cost=${android.os.SystemClock.uptimeMillis() - startedAt}ms bytes=${bytes.size}",
        )
        return okio.Buffer().write(bytes)
    }

    private fun decodeImage(imageSource: BufferedSource): Bitmap? {
        return try {
            // Komiho: 走统一整图解码（系统解码失败再走 JNI）——AVIF 在部分机型系统解不出，
            // 原先这里直接给 null，双页合并会退化成单页显示。
            ImageUtil.decodeFullBitmap(imageSource)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { "Cannot decode image error=${e.javaClass.simpleName}" }
            null
        }
    }

    private fun calculateCenterMargin(height: Int, height2: Int): Int {
        return if (viewer.config.centerMarginType and PagerConfig.CenterMarginType.DOUBLE_PAGE_CENTER_MARGIN > 0 &&
            !viewer.config.imageCropBorders
        ) {
            96 / (this.height.coerceAtLeast(1) / max(height, height2).coerceAtLeast(1)).coerceAtLeast(1)
        } else {
            0
        }
    }

    private fun updateProgress(progress: Int) {
        scope.launch {
            if (progress == 100) {
                progressIndicator?.hide()
            } else {
                progressIndicator?.setProgress(progress)
            }
        }
    }

    private fun splitDoublePages(key: PagerPreparedCache.PageKey) {
        scope.launch {
            delay(100)
            if (!viewer.config.doublePages || !key.needsSpreadRebuild(page, extraPage)) return@launch
            viewer.splitDoublePages(page)
            if (extraPage?.fullPage == true || page.fullPage) {
                extraPage = null
            }
        }
    }

    // dualPageSplitActive excludes paired pages, so there is no center padding.
    private fun splitInHalf(imageSource: BufferedSource): BufferedSource =
        ImageUtil.splitInHalf(imageSource, splitSideFor(viewer, page), 0)

    /**
     * Called when the page has an error.
     */
    private fun setError(error: Throwable?, physicalPage: ReaderPage = page) {
        failures.record(physicalPage.loadTarget, error)
        renderedKey = null
        viewer.preparedCache.remove(viewer.preparedCache.key(page, extraPage))
        viewer.activity.viewModel.onPageInvalidated(page)
        displayedKey = null
        decodedSecond = null
        displayFailed = true
        progressDeferred = false
        viewer.onDisplayStateChanged(this)
        progressIndicator?.hide()
        // Komiho: 页级失败（解码 / 读取 / 拆页）原先只显示在屏幕上，导出的诊断日志里看不到。
        // 带错误类型与页号记一条，才能区分「某页文件缺失」「解码器不支持」还是「章节已被回收」。
        if (error != null) {
            eu.kanade.tachiyomi.diagnostic.DiagLog.e(
                "ReaderPage",
                "页加载失败 page=${physicalPage.number} error=${error.javaClass.simpleName}",
            )
        }
        showErrorLayout(requireNotNull(failures.current))
        // Komiho: 触发「正在打开」窗口的章节首图解码失败 → 收起提示（与 onImageLoaded 同源，避免卡在错误页上）。
        if (page.chapter.chapter.id != null &&
            page.chapter.chapter.id == viewer.activity.viewModel.openingChapterId
        ) {
            viewer.activity.viewModel.notifyFirstPageRendered()
        }
    }

    // The old preview may still be on screen after submitting a full spread.
    // Wait for its decode callback before retiring the held local page.
    internal val waitingForRequestedSecond: Boolean
        get() = extraPage != null && viewer.waitingForRequestedSecond(extraPage, decodedSecond)
    internal val displayReady: Boolean
        get() = displayedKey?.matches(page, extraPage) == true && !waitingForRequestedSecond
    internal var displayFailed = false
        private set

    internal fun displaysScan(target: ReaderPage): Boolean =
        page === target && extraPage == null && displayReady && (tiledPortrait || decodedHalf != null) &&
            viewer.preparedCache.matchesDisplayedScan(page, renderedKey, renderedEnhancementKey)

    internal val transportFailurePage: ReaderPage?
        get() = failures.current?.takeIf { it.cause is KomgaTransportException }?.page

    override fun onImageLoaded() {
        if (failures.current != null) return
        val key = decodingKey ?: return
        if (!key.matches(page, extraPage)) return
        displayedKey = key
        decodedSecond = displayedSecond
        displayFailed = false
        progressDeferred = false
        viewer.onDisplayStateChanged(this)
        super.onImageLoaded()
        progressIndicator?.hide()
        // MihonSY: page image is Ready — let the auto-webtoon check run immediately
        // (its own guards make it a cheap no-op once done/decided).
        viewer.activity.onPageLoaded(page, decodedSecond)
    }

    /**
     * Called when an image fails to decode.
     */
    override fun onImageLoadError(error: Throwable?) {
        if (decodingKey?.matches(page, extraPage) == false) return
        super.onImageLoadError(error)
        if (failures.current == null) setError(error)
    }

    /**
     * Called when an image is zoomed in/out.
     */
    override fun onScaleChanged(newScale: Float) {
        super.onScaleChanged(newScale)
        viewer.activity.hideMenu()
    }

    private fun showErrorLayout(failure: SpreadErrors.Failure): ReaderErrorBinding {
        val error = failure.cause
        if (error is ArchivePasswordException) {
            viewer.activity.viewModel.openArchivePasswordDialog()
        } else if (error is PdfPasswordException) {
            viewer.activity.viewModel.openPdfPasswordDialog(wrongPassword = error.wrongPassword)
        }
        if (errorLayout == null) {
            errorLayout = ReaderErrorBinding.inflate(LayoutInflater.from(context), this, true)
            errorLayout?.actionRetry?.viewer = viewer
            errorLayout?.actionRetry?.setOnClickListener {
                failures.retry { current ->
                    when (val cause = current.cause) {
                        is ArchivePasswordException -> viewer.activity.viewModel.openArchivePasswordDialog()
                        is PdfPasswordException -> viewer.activity.viewModel.openPdfPasswordDialog(cause.wrongPassword)
                        else -> current.page.chapter.pageLoader?.retryPage(current.page)
                    }
                }
            }
        }

        val binding = requireNotNull(errorLayout)
        if (binding.showPageListError(error, failure.page)) {
            updateErrorVisibility()
            return binding
        }

        val imageUrl = failure.page.imageUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
        errorLayout?.actionOpenInWebView?.apply {
            isVisible = imageUrl != null
            if (imageUrl != null) {
                this.viewer = this@PagerPageHolder.viewer
                setOnClickListener {
                    val sourceId = this@PagerPageHolder.viewer.activity.viewModel.manga?.source
                    context.startActivity(WebViewActivity.newIntent(context, imageUrl, sourceId))
                }
            } else {
                setOnClickListener(null)
            }
        }

        errorLayout?.errorMessage?.text = if (error is KomgaTransportException) {
            val resource = if (viewer.activity.viewModel.isKomgaNetworkConnected) {
                R.string.komga_reader_failed_page
            } else {
                R.string.komga_reader_waiting_page
            }
            context.getString(resource, failure.page.number)
        } else {
            with(context) { error?.formattedMessage } ?: context.stringResource(MR.strings.decode_image_error)
        }

        updateErrorVisibility()
        return errorLayout!!
    }

    // The held bitmap lets navigation gestures through. Its panel owns retry until it is removed.
    internal fun updateErrorVisibility() {
        errorLayout?.root?.isVisible = !viewer.isHoldingPage
    }

    /**
     * Removes the decode error layout from the holder, if found.
     */
    private fun removeErrorLayout() {
        errorLayout?.root?.let(::removeView)
        errorLayout = null
    }
}
