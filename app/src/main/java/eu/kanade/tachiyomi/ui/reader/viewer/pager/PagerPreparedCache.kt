package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.SystemClock
import coil3.BitmapImage
import coil3.imageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.size.Precision
import eu.kanade.tachiyomi.data.coil.PngHalf
import eu.kanade.tachiyomi.data.coil.cropBorders
import eu.kanade.tachiyomi.data.coil.cropBordersAggressive
import eu.kanade.tachiyomi.data.coil.customDecoder
import eu.kanade.tachiyomi.data.coil.enhanced
import eu.kanade.tachiyomi.data.coil.pageIndex
import eu.kanade.tachiyomi.data.coil.prewarm
import eu.kanade.tachiyomi.data.coil.splitColumns
import eu.kanade.tachiyomi.data.coil.splitSide
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.KomgaSplitResume
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.util.PdfRenderPostProcess
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderImageProcessing
import eu.kanade.tachiyomi.ui.reader.viewer.readerImageProcessing
import eu.kanade.tachiyomi.util.EnhanceTimings
import eu.kanade.tachiyomi.util.image.ToneCurveLut
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import logcat.LogPriority
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * Pager 单页的「预处理结果」（SY: Page 模式流畅度优化 A+B+C）。
 *
 * Webtoon 流畅的核心是「解码好了等你滑」（RecyclerView 提前 bind）；Pager 过去是
 * 「你滑了才开始解码」（holder 在滑动当下才实例化并跑完整条 stream→处理→解码链）。
 * 本类把这条链的产物缓存下来：
 * - [source]：处理完成后的整图（内存 Buffer 系；回放用 [BufferedSource.peek]，消费不消耗本体）
 * - [isAnimated] / [background]：C 优化——动图/背景标志全链路只解析一次
 * - [decodedBitmap]：图像增强开启时的屏幕尺寸预解码结果（Lanczos 在滑动前完成），
 *   非空时 holder 直接走 bitmap 路径，不再二次解码
 *
 * [enhancementMode] / [cropBorders] 记录生成时的设置，读取时校验，设置变更即失效。
 * 2026-09-19 起改用 [enhancementKey]（覆盖所有影响像素的设置）—— 见 get()。
 */
class PagerPreparedPage(
    val source: BufferedSource,
    /** 双页合并的原始第二页流；仅 [layoutApplied]=false 的合并分支缓存它，供 holder 补跑布局。 */
    val source2: BufferedSource?,
    val isAnimated: Boolean,
    val background: Drawable?,
    val decodedBitmap: Bitmap?,
    val enhancementMode: Int,
    val cropBorders: Boolean,
    /**
     * Komiho (2026-09-19): 「会影响像素的设置」指纹，取自 [ReaderPreferences.enhancementCacheKey]。
     * 读取时与当前设置比对，不一致即作废。
     *
     * 在准备工作开始前读取。解码期间切换设置时，旧位图不能标记为新设置的结果。
     */
    val enhancementKey: String,
    /** 增强预解码耗时（毫秒）；-1 = 未走预解码（关闭/动图/失败/布局未应用）。 */
    val enhanceElapsedMillis: Long,
    /** false = 仅完成通用预处理（流物化+嗅探），布局处理（分割/合并）留待 holder 补跑。 */
    val layoutApplied: Boolean,
    /**
     * Komiho (2026-10-13): 本次预解码**真出了增强图**（解码器登记了成功计时）。
     * false 而 [decodedBitmap] 非空 = 这幅位图没增强（被抢占打断 / 门禁跳过 / 失败）——
     * holder 据此在停顿后补算一次（见 `PagerPageHolder.maybeReEnhance`），
     * 角标也据此显示「跳过」而不是冒充引擎 OK + 假耗时。
     */
    val enhanced: Boolean = false,
    /**
     * Komiho (2026-10-16): 这份**未增强**的结果是「被抢占」造成的 ⇒ **可重试**、不该当终态。
     * 由 `finishLayout` 依 `EnhanceTimings.hasInterrupted`（抢占当场登记、按页保留）判定。
     *
     * 这类结果**不写入 [PagerPreparedCache]**（收口在 `put`）：它只是临时产物，回翻/停顿后应当
     * 重新预解码再跑一次 NPU。否则会复现 issue #8 —— 「翻回被跳过的页还是原图，只有退出漫画
     * 重进才恢复」（章节重载会 clear 缓存）。
     *
     * 与它的边界：永久跳过（尺寸门 / HARDWARE / 输入已回收 / 增强关闭 / 动图 / 双页副作用分支
     * `layoutApplied=false`）一律 false —— 那些页重算也只会被同一道门挡回来，照旧缓存。
     */
    val retryable: Boolean = false,
    /** True only when both images were merged into this output, including on cache hits. */
    val mergedSecond: Boolean = false,
    /** Unmodified JPEG, decoded as tiles relative to this half only. */
    val splitRegion: Rect? = null,
    /** Region decoded once, with the image settings captured in enhancementKey. */
    val decodedHalf: ImageUtil.Side? = null,
    /** Also set for tiled and deferred halves. The adapter may have lost its slot. */
    val splitSide: ImageUtil.Side? = decodedHalf,
    val decodedAhead: Boolean = false,
    /** Deliver exhausted PNG allocations to waiting holders without caching or retrying the whole image. */
    val splitAllocationFailure: OutOfMemoryError? = null,
) {
    internal fun needsSplitSlot(page: ReaderPage): Boolean = splitSide != null && page !is InsertPage

    // Physical-page prefetch may already have the compressed spread. It still
    // needs a region decode when it becomes the second logical neighbour.
    internal val pendingSplitDecode: Boolean
        get() = splitSide != null && !layoutApplied && !decodedAhead && !isAnimated &&
            source2 == null && source is Buffer
}

/**
 * 前页、当前页和后页的预处理结果。单页或配对的任一页换版后，
 * 缓存与尚未完成的解码任务均保留原先的图像标识。
 */
class PagerPreparedCache(
    private val maxSize: Int = 3,
    private val splitSide: (ReaderPage) -> ImageUtil.Side? = { null },
    private val enhancementKey: () -> String = { Injekt.get<ReaderPreferences>().enhancementCacheKey() },
) {

    private val lock = Any()
    private val map = LinkedHashMap<PageKey, PagerPreparedPage>(8, 0.75f, true)

    // Keep the usual three most recent results, including non-split and compressed pages.
    // Only a displaced decoded half can use the extra budget. The key holds no page or view.
    private val history = LinkedHashMap<PageKey, PagerPreparedPage>(16, 0.75f, true)
    private var historyBytes = 0L
    private var evicted = 0L
    @Volatile private var historyLimit = SplitHistory.OFF
    internal val retainHalves get() = historyLimit != SplitHistory.OFF
    @Volatile internal var generation = 0L
        private set

    // Unlike generation (a cache write barrier), this revision also separates workers
    // when pixels change without a change of side, e.g. rotating a spread the other way.
    private data class Layout(val revision: Long, val pending: Boolean)
    private val layout = MutableStateFlow(Layout(0, false))
    internal val layoutPending get() = layout.value.pending

    /** Called on the UI thread once per batch, including an edit that is later reverted. */
    internal fun beginLayoutChange() {
        if (layoutPending) return
        layout.value = Layout(layout.value.revision + 1, true)
        clear()
    }

    internal fun finishLayoutChange() {
        if (layoutPending) layout.value = layout.value.copy(pending = false)
    }

    /** Ready may only be emitted once. Retry a render interrupted by a settings change,
     * even when reverting the change means that no new holder will be created.
     * Waiting stays inside collectLatest, so detach, replacement and errors cancel it. */
    internal suspend fun renderWhenSettled(render: suspend () -> Unit) {
        while (true) {
            val before = layout.value
            if (before.pending) {
                layout.first { !it.pending }
                continue
            }
            render()
            if (layout.value == before) return
        }
    }

    data class PageKey(
        val first: Any,
        val second: Any?,
        val index: Int,
        val side: ImageUtil.Side? = null,
        val revision: Long = 0,
    ) {
        fun matches(page: ReaderPage, extra: ReaderPage?) =
            first === page.renderIdentity && second === extra?.renderIdentity
    }

    fun key(page: ReaderPage, extraPage: ReaderPage?) =
        PageKey(
            page.renderIdentity, extraPage?.renderIdentity, page.index,
            if (extraPage == null) splitSide(page) else null, layout.value.revision,
        )

    internal fun retainSplitHistory(limit: SplitHistory) = synchronized(lock) {
        if (limit == historyLimit) return@synchronized
        if (retainHalves) generation++
        historyLimit = limit
        history.clear()
        historyBytes = 0L
    }

    internal fun splitStats(): String = synchronized(lock) {
        "splitReuse=$retainHalves historyCount=${history.size} historyBytes=$historyBytes evicted=$evicted tier=$historyLimit"
    }

    private fun removeHistory(key: PageKey): PagerPreparedPage? {
        val old = history.remove(key) ?: return null
        historyBytes -= requireNotNull(old.decodedBitmap).allocationByteCount
        return old
    }

    private fun remember(key: PageKey, value: PagerPreparedPage) {
        if (!retainHalves || value.decodedHalf == null) return
        val bitmap = value.decodedBitmap ?: return
        if (bitmap.isRecycled || bitmap.allocationByteCount > historyLimit.maxHalfBytes) return
        history[key] = value
        historyBytes += bitmap.allocationByteCount
        // A displayed holder can still own the same bitmap after eviction. Never recycle it here.
        while (historyBytes > historyLimit.maxBytes || history.size > historyLimit.maxEntries) {
            removeHistory(history.keys.first())
            evicted++
        }
    }

    /** A live tile set or decoded half can outlast its entry in the prepared cache. */
    internal fun matchesDisplayedScan(page: ReaderPage, rendered: PageKey?, settings: String): Boolean =
        page.status == Page.State.Ready && rendered == key(page, null) && settings == enhancementKey()

    /** Recheck the speculative request on the UI thread after the file was read on IO. */
    internal fun canPublishSplitAhead(
        page: ReaderPage,
        chapter: ReaderChapter?,
        requested: PageKey,
        settings: String,
        started: Long,
    ): Boolean = retainHalves && generation == started && !layoutPending &&
        page !is InsertPage && chapter != null && page.chapter === chapter && chapter.ownsTurnPage(page) &&
        page.stream != null && requested.side != null && matchesDisplayedScan(page, requested, settings)

    /**
     * Komiho (2026-10-25): 「这一页正在算」的单飞表。
     *
     * 解决的问题：预载正在算 N+1，用户翻到 N+1 时 holder 只看自己的 `renderedKey`（没算过），
     * 于是**另起一次** prepare —— 两次抢同一把原生锁，先到的那次（预载）被打断，白算一遍，
     * 而且那一页最终可能落成 skip。
     *
     * 现在两个入口都走 `PagerViewer.prepareShared()`：一个算、其他等结果。
     */
    private data class InFlightKey(val pages: PageKey, val enhancementKey: String)

    private val inFlight = HashMap<InFlightKey, CompletableDeferred<PagerPreparedPage?>>()

    /**
     * 登记「我在算这一页」。
     *
     * @return 非 null = 别人已在算，调用方应 `await()` 它的结果而不是重算。
     */
    fun beginInFlight(
        key: PageKey,
        enhancementKey: String,
        mine: CompletableDeferred<PagerPreparedPage?>,
        promote: PagerPreparedPage? = null,
    ): CompletableDeferred<PagerPreparedPage?>? = synchronized(lock) {
        val request = InFlightKey(key, enhancementKey)
        val existing = inFlight[request]
        if (existing != null) return@synchronized existing
        // A background producer can finish between the caller's miss and
        // registration. Do not let a second decode overwrite that result.
        get(key)?.takeIf { it.enhancementKey == enhancementKey }?.let {
            if (it !== promote || !it.pendingSplitDecode) {
                return@synchronized CompletableDeferred<PagerPreparedPage?>(it)
            }
            // Take the bytes and register the decoder under the same lock.
            // A holder arriving afterwards must join instead of decoding again.
            remove(key)
        }
        inFlight[request] = mine
        null
    }

    /** 结束登记并把结果广播给所有等待者。**必须在 finally 里调用**（含取消与异常）。 */
    fun endInFlight(key: PageKey, enhancementKey: String, prepared: PagerPreparedPage? = null) {
        val (pending, result) = synchronized(lock) {
            val pending = inFlight.remove(InFlightKey(key, enhancementKey))
            // A trim can race a successful decode. Its waiters still need the original
            // layout result (including raw bytes or a tiled region), independent of the LRU.
            val fresh = prepared?.takeIf {
                key.revision == layout.value.revision && !it.retryable && (it.splitSide == null || it.splitSide == key.side) &&
                    it.enhancementKey == enhancementKey && enhancementKey == this.enhancementKey()
            }
            pending to (fresh ?: get(key)?.takeIf { it.enhancementKey == enhancementKey })
        }
        pending?.complete(result)
    }

    fun get(key: PageKey): PagerPreparedPage? = synchronized(lock) {
        if (layoutPending || key.revision != layout.value.revision) return null
        val recent = map[key]
        val value = recent ?: history[key] ?: return null
        if (value.enhancementKey != enhancementKey()) {
            remove(key)
            return null
        }
        // On reversal the hot entries are now in history. Promote them so a budget
        // change keeps the three most recently used results, not the old forward tail.
        if (recent == null) {
            removeHistory(key)
            storeRecent(key, value)
        }
        value
    }

    private fun storeRecent(key: PageKey, value: PagerPreparedPage) {
        map[key] = value
        if (map.size > maxSize) {
            val (oldestKey, oldestValue) = map.entries.first()
            map.remove(oldestKey)
            remember(oldestKey, oldestValue)
        }
    }

    fun put(
        key: PageKey,
        value: PagerPreparedPage,
        generation: Long = this.generation,
        input: PagerPreparedPage? = null,
        directHit: Boolean = false,
    ) = synchronized(lock) {
        // A holder may finish layout after a trim, or join an older in-flight
        // request after it. Promote only the exact input still owned by this cache.
        if (layoutPending || key.revision != layout.value.revision || generation != this.generation ||
            value.splitAllocationFailure != null
        ) return@synchronized
        if (input != null) {
            // Access-order lookup refreshes the LRU even if a split insertion touched
            // other pages after get(). A half displaced to history still needs promotion.
            val recent = map[key]
            if (input !== (recent ?: history[key])) return@synchronized
            if (directHit && recent === value && value.layoutApplied) return@synchronized
        }
        if (value.enhancementKey != enhancementKey() ||
            value.splitSide != null && value.splitSide != key.side
        ) return@synchronized
        // Komiho (2026-10-16): 可重试的降级结果（被抢占、没增强）**不入缓存** —— 见
        // [PagerPreparedPage.retryable]。收口在这个唯一写入口：两个写入者（预热 / holder）
        // 都不必各自记得判，也不会漏。留一条日志，便于从导出日志核对「降级没沉淀」。
        if (value.retryable) {
            eu.kanade.tachiyomi.diagnostic.DiagLog.d(
                "Waifu2xCache",
                "drop-degraded page=${key.index} enhanceMs=${value.enhanceElapsedMillis}",
            )
        } else {
            removeHistory(key)
            storeRecent(key, value)
        }
    }

    /**
     * Komiho (2026-10-13): 作废指定条目。停顿补算（`PagerPageHolder.maybeReEnhance`）用：
     * 缓存里那份是**未增强**的位图，不删的话回翻再命中还是原图。
     */
    fun remove(key: PageKey) = synchronized(lock) { map.remove(key) ?: removeHistory(key) }

    fun clear() = synchronized(lock) {
        generation++
        map.clear()
        historyLimit = SplitHistory.OFF
        history.clear()
        historyBytes = 0L
    }
}

/**
 * holder 与后台预热共用。预热可在像素解码前报告宽图，由 viewer 验证并插页。
 *
 * C 方案分层：所有页都完成「通用预处理」（流物化 + 动图嗅探）；能无副作用完成布局
 * （process/merge 的纯分支）的页继续做背景选择 + 增强预解码（layoutApplied=true）；
 * 副作用分支（双页分割 onPageSplit、双页合并 splitDoublePages）返回 layoutApplied=false
 * 的通用预处理结果，布局处理由 holder 补跑（applyLegacyLayout）。
 */
object PagerPagePreparer {

    // A decoder can throw on cancellation, or translate it to a null/error result.
    // Only a live request may fall back to decoding and re-encoding an entire spread.
    internal suspend inline fun <T> tryDecode(decode: () -> T): Result<T> {
        val context = currentCoroutineContext()
        context.ensureActive()
        val result = runCatching(decode)
        context.ensureActive()
        return result.onFailure { if (it is CancellationException) throw it }
    }

    /**
     * 预渲染位图能进缓存的像素上限 —— 按**当前可用堆**动态给，不写死。
     *
     * 位图 4 字节/像素；预处理缓存默认 3 份、外加正在显示的 1 份，所以按可用堆的 1/16 取
     * （×4 份 ≈ 1/4 堆），再夹在 4MP–24MP 之间。超限的页回落到「编码成字节」路径
     * （那类大页改用 JPEG 编码，只有几 MB），显示效果不受影响。
     */
    private fun prerenderPixelBudget(): Long {
        val freeBytes = Runtime.getRuntime().let { it.maxMemory() - (it.totalMemory() - it.freeMemory()) }
        return (freeBytes / 16).coerceIn(4_000_000L, 24_000_000L)
    }

    /**
     * 处理一页并返回预处理结果；返回 null 仅表示流不可用或管线异常（此时 holder 走完整旧管线）。
     * [viewHeight] 用于宽页居中边距计算；holder 传自身高度，预热传 pager 高度（两者等高）。
     */
    suspend fun preparePure(
        viewer: PagerViewer,
        page: ReaderPage,
        extraPage: ReaderPage?,
        viewHeight: Int,
        enhancementKey: String,
        onWidePageAhead: (suspend () -> Unit)? = null,
        staged: PagerPreparedPage? = null,
    ): PagerPreparedPage? {
        // Komiho (2026-11-04): 已渲染好的位图（PDF 渲染兜底页）直接产出结果，跳过
        // 「栅格化 → 编码成 WebP/JPEG → 再解码」的往返（实测省 250–470ms/页）。
        //
        // ⚠️ 双页拆分 / 旋转合并**不走这条旁路**：那两步是在字节流上做的（`process()` 里
        // `dualPageRotateToFit` / `splitInHalf`，还带 `InsertPage` 的虚拟页插队），位图旁路绕过去
        // 后就等于「双页功能失效」——所以这两种设置开启时让给下面的字节路径。
        val dualPageActive = viewer.config.dualPageSplit || viewer.config.dualPageRotateToFit ||
            viewer.config.doublePages || extraPage != null
        if (!dualPageActive) {
            page.preRenderedBitmap?.let { provider ->
                val raw = tryDecode { withIOContext { provider() } }.getOrNull()
                if (raw != null && !raw.isRecycled) {
                    // 增强 / E-Ink 直接在这张位图上做 —— 不再编码成 WebP/JPEG 再交给 Coil 解码。
                    val viewWidth = viewer.activity.resources.displayMetrics.widthPixels
                    val processed = tryDecode {
                        withIOContext {
                            PdfRenderPostProcess.process(
                                raw,
                                viewWidth = viewWidth,
                                viewHeight = viewHeight,
                                pageIndex = page.index,
                            )
                        }
                    }.getOrNull()
                    val bitmap = processed?.bitmap ?: raw
                    if (bitmap.width.toLong() * bitmap.height > prerenderPixelBudget()) {
                        // 超大页（如 1440×15050 = 21MP ≈ 86MB ARGB）：缓存放不下几张，回落字节路径。
                        runCatching { bitmap.recycle() }
                    } else if (!bitmap.isRecycled) {
                        val enhanceMs = processed?.enhanceMillis ?: -1L
                        return PagerPreparedPage(
                            source = Buffer(),
                            source2 = null,
                            isAnimated = false,
                            background = null,
                            decodedBitmap = bitmap,
                            enhancementMode = Injekt.get<ReaderPreferences>().enhancementMode.get(),
                            cropBorders = viewer.config.imageCropBorders,
                            enhancementKey = enhancementKey,
                            // 传真实耗时：之前写死 -1，角标把「已经跑过 AI 的页」显示成跳过。
                            enhanceElapsedMillis = enhanceMs,
                            layoutApplied = true,
                            // enhanced=true：源字节为空，不能让「停顿补算」拿空 buffer 去重建。
                            enhanced = true,
                            retryable = false,
                        )
                    }
                }
            }
        }
        val splitImage = KomgaSplitResume.imageToIdentify(page, viewer.splitResumePage)
        val streamFn = page.stream ?: return null
        val config = viewer.config
        val enhancementMode = Injekt.get<ReaderPreferences>().enhancementMode.get()
        return withIOContext {
            try {
                // C：整图一次性物化进内存 Buffer（共享分段），后续所有 peek/回放零重复 IO
                val source1 = (staged?.source as? Buffer)?.clone() ?: streamFn().use { Buffer().readFrom(it) }
                ensureActive()
                KomgaSplitResume.identify(splitImage, source1)
                val source2 = extraPage?.stream?.invoke()?.use { Buffer().readFrom(it) }
                // C：动图标志只嗅探一次，handleWideImage 等下游直接复用（旧实现会重复嗅探）
                val isAnimated = staged?.isAnimated ?: (
                    ImageUtil.isAnimatedAndSupported(source1) ||
                        (source2 != null && ImageUtil.isAnimatedAndSupported(source2))
                    )

                if (config.dualPageSplitActive) {
                    val splitAhead = onWidePageAhead != null
                    if ((page is InsertPage || splitAhead) && !config.dualPageRotateToFit) {
                        prepareSplit(viewer, page, source1, enhancementMode, enhancementKey, onWidePageAhead)?.let {
                            return@withIOContext it
                        }
                    }
                    // Defer an unsupported insert to the holder with the original bytes.
                    // A waiter can still try the normal region path before re-encoding.
                    ensureActive()
                    val itemSource = if (splitAhead && page is InsertPage) null else processPure(viewer, page, source1)
                    if (itemSource == null) {
                        return@withIOContext PagerPreparedPage(
                            source = source1,
                            source2 = null,
                            splitSide = splitSideFor(viewer, page),
                            decodedAhead = splitAhead,
                            isAnimated = isAnimated,
                            background = null,
                            decodedBitmap = null,
                            enhancementMode = enhancementMode,
                            cropBorders = config.imageCropBorders,
                            enhancementKey = enhancementKey,
                            enhanceElapsedMillis = -1L,
                            layoutApplied = false,
                        )
                    }
                    finishLayout(viewer, itemSource, isAnimated, enhancementMode, enhancementKey, config, page.index, page.skipEnhance)
                } else {
                    val itemSource = mergePure(viewer, page, extraPage, source1, source2, isAnimated, viewHeight)
                    if (itemSource == null) {
                        // C 方案：合并分支（splitDoublePages 副作用）——同上，缓存通用预处理结果
                        PagerPreparedPage(
                            source = source1,
                            source2 = source2,
                            isAnimated = isAnimated,
                            background = null,
                            decodedBitmap = null,
                            enhancementMode = enhancementMode,
                            cropBorders = config.imageCropBorders,
                            enhancementKey = enhancementKey,
                            enhanceElapsedMillis = -1L,
                            layoutApplied = false,
                        )
                    } else {
                        finishLayout(viewer, itemSource, isAnimated, enhancementMode, enhancementKey, config, page.index, page.skipEnhance)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ensureActive()
                logcat(LogPriority.INFO, e) { "pager preparePure failed, falling back to legacy path" }
                null
            }
        }
    }

    /** 布局完成后的收尾：背景选择 + 计时的增强预解码（A）。 */
    private suspend fun finishLayout(
        viewer: PagerViewer,
        itemSource: BufferedSource,
        isAnimated: Boolean,
        enhancementMode: Int,
        enhancementKey: String,
        config: PagerConfig,
        pageIndex: Int,
        skipEnhance: Boolean,
    ): PagerPreparedPage {
        val background = if (!isAnimated) {
            ImageUtil.pageBackground(viewer.activity, itemSource, config.automaticBackground)
        } else {
            null
        }
        val decodeStart = android.os.SystemClock.uptimeMillis()
        val bitmap = maybePreDecodeEnhanced(
            viewer,
            itemSource,
            isAnimated,
            enhancementMode,
            config.imageCropBorders,
            pageIndex,
            skipEnhance,
        )
        // Komiho: 角标口径 —— 优先用解码器登记的「解码 + 增强实际计算耗时」（已剔除等锁与
        // 线程排队，见 EnhanceTimings）；取不到才回退旧口径（Coil 外层墙钟，含排队会虚高，
        // 实测同一页可被显示成 6.9s / 12.1s，而实际只花 2.7s）。
        // Komiho (2026-10-13): 这份计时**只有增强成功才登记**（见 TachiyomiImageDecoder），
        // 所以 pureEnhanceMs != null 等价于「这幅位图真增强过」。被抢占打断（abort）的页
        // 两者皆空：enhanceElapsedMillis 置 -1（角标显示跳过），enhanced=false 供 holder 补算。
        val pureEnhanceMs = EnhanceTimings.take(pageIndex)
        val enhancedOk = pureEnhanceMs != null
        // Komiho (2026-10-16): 「可重试的降级」= 有图可出但没增强，且这次没增强是**被抢占**造成的
        // （`EnhanceTimings.markInterrupted` 由 MihonSyEnhancer 在抢占当场登记、按页保留），
        // 同时也不是「永久跳过」（尺寸门 / HARDWARE / 输入已回收）。这类结果不写缓存。
        // 注意这里两个查询都是**只读**：标记的消费留给 holder 的停顿补算与角标，不能被这里吃掉。
        val retryable = bitmap != null && !enhancedOk &&
            EnhanceTimings.hasInterrupted(pageIndex) && !EnhanceTimings.hasSkipped(pageIndex)
        return PagerPreparedPage(
            source = if (bitmap != null && !retryable) Buffer() else itemSource,
            source2 = null,
            isAnimated = isAnimated,
            background = background,
            decodedBitmap = bitmap,
            enhancementMode = enhancementMode,
            cropBorders = config.imageCropBorders,
            enhancementKey = enhancementKey,
            enhanceElapsedMillis = if (bitmap != null && enhancedOk) {
                pureEnhanceMs ?: (android.os.SystemClock.uptimeMillis() - decodeStart)
            } else {
                -1L
            },
            layoutApplied = true,
            enhanced = enhancedOk,
            retryable = retryable,
        )
    }

    /** 宽图的首半张需要由 holder 调用 onPageSplit 插页，此时返回 null 留待补跑布局。 */
    private fun processPure(viewer: PagerViewer, page: ReaderPage, imageSource: BufferedSource): BufferedSource? {
        val config = viewer.config
        if (config.dualPageRotateToFit) {
            return if (ImageUtil.isWideImage(imageSource)) {
                val rotation = if (config.dualPageRotateToFitInvert) -90f else 90f
                ImageUtil.rotateImage(imageSource, rotation)
            } else {
                imageSource
            }
        }

        if (page is eu.kanade.tachiyomi.ui.reader.model.InsertPage) {
            return splitInHalfPure(viewer, page, imageSource)
        }

        if (!ImageUtil.isWideImage(imageSource)) {
            return imageSource
        }

        // 宽页 + 双页分割：旧管线会 onPageSplit 插入 InsertPage（副作用）→ 放弃
        return null
    }

    /** 双页合并可能引发拆页，交由 PagerPageHolder.layoutPage 处理。 */
    private fun mergePure(
        viewer: PagerViewer,
        page: ReaderPage,
        extraPage: ReaderPage?,
        imageSource: BufferedSource,
        imageSource2: BufferedSource?,
        isAnimated: Boolean,
        viewHeight: Int,
    ): BufferedSource? {
        if (imageSource2 == null) {
            return handleWideImagePure(viewer, imageSource, isAnimated, viewHeight)
        }
        // 原实现无副作用的唯一分支：fullPage 已置位时直接原样返回
        if (page.fullPage) return imageSource
        return null
    }

    /** 对应 PagerPageHolder.handleWideImage()，C：复用已解析的 isAnimated，不再重复嗅探。 */
    private fun handleWideImagePure(
        viewer: PagerViewer,
        imageSource: BufferedSource,
        isAnimated: Boolean,
        viewHeight: Int,
    ): BufferedSource {
        val config = viewer.config
        return if (
            !isAnimated &&
            viewHeight > 0 &&
            config.centerMarginType and PagerConfig.CenterMarginType.WIDE_PAGE_CENTER_MARGIN > 0 &&
            !config.imageCropBorders &&
            ImageUtil.isWideImage(imageSource)
        ) {
            ImageUtil.addHorizontalCenterMargin(imageSource, viewHeight, viewer.config.pageCanvasColor)
        } else {
            imageSource
        }
    }

    // Bounds alone can succeed on a truncated file. Leave ambiguous inputs to the
    // regular holder, including otherwise readable files with nonstandard trailers.
    private val jpegEnd = "ffd9".decodeHex()
    private val pngEnd = "0000000049454e44ae426082".decodeHex()

    internal suspend fun confirmSpread(
        page: ReaderPage,
        source: BufferedSource,
        jpeg: Boolean,
        width: Int,
        height: Int,
        onWidePageAhead: (suspend () -> Unit)?,
    ): Boolean {
        if (height <= 0 || width <= height) return false
        if (onWidePageAhead != null && page !is InsertPage && source is Buffer) {
            val end = if (jpeg) jpegEnd else pngEnd
            if (source.size >= end.size && source.rangeEquals(source.size - end.size, end)) onWidePageAhead()
        }
        return true
    }

    internal suspend fun prepareSplit(
        viewer: PagerViewer,
        page: ReaderPage,
        source: BufferedSource,
        enhancementMode: Int,
        enhancementKey: String,
        onWidePageAhead: (suspend () -> Unit)? = null,
    ): PagerPreparedPage? {
        val config = viewer.config
        if (!config.dualPageSplitActive || config.dualPageRotateToFit || config.imageCropBorders ||
            config.automaticBackground || enhancementMode != 0 || Injekt.get<ReaderPreferences>().denoiseLevel.get() != 0
        ) return null
        val ui = Injekt.get<UiPreferences>()
        if (!ui.isEinkModeActive) return null
        val type = ImageUtil.findImageType { source.peek().inputStream() }
        val jpeg = type == ImageUtil.ImageType.JPEG
        if (!jpeg && type != ImageUtil.ImageType.PNG) return null
        val side = splitSideFor(viewer, page)
        val gamma = ToneCurveLut.appliesAtDecode() && Injekt.get<ReaderPreferences>().gammaValueOrNull() != null
        val bitmap: Bitmap?
        val region: Rect?
        var allocationFailure: OutOfMemoryError? = null
        val filtered = ui.isEinkGrayscaleActive || gamma
        val (width, height) = ImageUtil.readImageSize { source.peek().inputStream() } ?: return null
        // A joining holder waits for the shared bitmap. Publish the slot before
        // either decoder runs so the next turn can already reach the second half.
        if (!confirmSpread(page, source, jpeg, width, height, onWidePageAhead)) return null
        currentCoroutineContext().ensureActive()
        val ahead = onWidePageAhead != null
        val start = SystemClock.uptimeMillis()
        if (filtered) {
            // Bound speculative work even before the decoder determines its sample size.
            if (ahead && (width / 2).toLong() * height > 8L * 1024 * 1024) return null
            // Run the same filters and sampling as a visible holder, including PNG transparency.
            bitmap = maybePreDecodeEnhanced(
                viewer, source, false, enhancementMode, false, page.index, page.skipEnhance, side,
            ) ?: return null
            region = null
        } else {
            // SSIV can keep the original JPEG for full-resolution tiles at deeper zoom.
            val png = if (jpeg) null else PngHalf(width, height, side, cropBorders = false)
            val columns = png?.columns ?: splitColumns(width, side)
            val bounds = Rect(columns.first, 0, columns.last + 1, height)
            bitmap = try {
                val viewport = viewer.pager.width.toLong() * viewer.pager.height
                decodeSplitBitmap(viewer.activity, source, bounds, png, viewport)
            } catch (oom: OutOfMemoryError) {
                currentCoroutineContext().ensureActive()
                // Keep the compressed JPEG for zoomable tiles as on a budget miss.
                // Falling through to the legacy splitter would allocate the whole spread.
                if (!jpeg) allocationFailure = oom
                logSplit { "splitAllocationFallback=" + if (jpeg) "tiles" else "error" }
                null
            }
            if (bitmap == null && !jpeg && allocationFailure == null) return null
            region = if (bitmap == null && jpeg) bounds else null
        }
        logSplit {
            "splitDecode=${bitmap != null} side=$side ahead=$ahead filtered=$filtered " +
                "decodeMs=${SystemClock.uptimeMillis() - start} bytes=${bitmap?.allocationByteCount ?: 0}"
        }
        return PagerPreparedPage(
            source = if (region != null) source else Buffer(),
            splitRegion = region,
            decodedHalf = side.takeIf { bitmap != null && bitmap.allocationByteCount <= 32L * 1024 * 1024 },
            splitSide = side,
            decodedAhead = ahead,
            splitAllocationFailure = allocationFailure,
            source2 = null,
            isAnimated = false,
            background = null,
            decodedBitmap = bitmap,
            enhancementMode = enhancementMode,
            cropBorders = false,
            enhancementKey = enhancementKey,
            enhanceElapsedMillis = -1L,
            layoutApplied = true,
        )
    }

    private fun splitInHalfPure(viewer: PagerViewer, page: ReaderPage, imageSource: BufferedSource): BufferedSource =
        ImageUtil.splitInHalf(imageSource, splitSideFor(viewer, page), 0)

    /**
     * 增强预解码：与 ReaderPageImageView 增强路径同参（customDecoder + enhanced + 屏幕尺寸），
     * 用 [Buffer.clone] 喂数据不消耗缓存本体。失败静默返回 null，holder 回退原路径。
     */
    private suspend fun maybePreDecodeEnhanced(
        viewer: PagerViewer,
        source: BufferedSource,
        isAnimated: Boolean,
        enhancementMode: Int,
        cropBorders: Boolean,
        pageIndex: Int,
        skipEnhance: Boolean,
        side: ImageUtil.Side? = null,
    ): Bitmap? {
        // Komiho: E-Ink 灰阶化也要走预解码 —— 否则预热产出的位图与 holder 请求产出的
        // 不是同一张，首帧会先闪一下未灰阶化的图再跳一次。
        val einkGrayOn = Injekt.get<UiPreferences>().isEinkGrayscaleActive
        // Komiho: 13 以下的伽马走解码期 LUT，同样必须走这条链；否则预热出来的位图没套滤镜，
        // 首帧会和 holder 自己解码的结果不一致（一页两张图）。
        val gammaNeedsDecode = ToneCurveLut.appliesAtDecode() &&
            Injekt.get<ReaderPreferences>().gammaValueOrNull() != null
        if (isAnimated) return null
        // Komiho: 系统渲染兜底产出的位图无需再做增强（避免无谓 2x 放大）。
        // 灰阶化与增强是两件事，兜底页仍然要转灰阶。
        if (skipEnhance && !einkGrayOn && !gammaNeedsDecode) return null
        val processing = readerImageProcessing(
            source, enhancementMode, Injekt.get<ReaderPreferences>().denoiseLevel.get(), skipEnhance,
            needsFilters = einkGrayOn || gammaNeedsDecode,
        )
        if (processing == ReaderImageProcessing.DIRECT) return null
        val width = viewer.pager.width
        val height = viewer.pager.height
        if (width <= 0 || height <= 0) return null
        return tryDecode {
            val context = viewer.activity
            val request = ImageRequest.Builder(context)
                .data(source.peek())
                .memoryCachePolicy(CachePolicy.DISABLED)
                .diskCachePolicy(CachePolicy.DISABLED)
                // Komiho: 只在真增强时置 true。E-Ink 灰阶化单独走灰阶化分支，
                // 不该因此把解码目标抬到 2048 再回缩（白跑一趟高分辨率解码）。
                .enhanced(processing == ReaderImageProcessing.ENHANCE)
                .customDecoder(true)
                .splitSide(side)
                // Komiho 诊断：标出「这是预载请求」+ 页号，便于与 holder 侧请求区分。
                .prewarm(true)
                .pageIndex(pageIndex)
                .size(width, height)
                .precision(Precision.INEXACT)
                .cropBorders(cropBorders)
                // Komiho: 深度裁剪边缘 —— 与 holder 侧请求同参，否则预解码位图与实时解码不一致。
                .cropBordersAggressive(viewer.config.imageCropBordersAggressive)
                .crossfade(false)
                .build()
            val result = context.imageLoader.execute(request) as? SuccessResult
            (result?.image as? BitmapImage)?.bitmap
        }
            .onFailure { logcat(LogPriority.INFO, it) { "pager pre-decode failed, holder will decode in-view" } }
            .getOrNull()
    }
}

internal fun splitSideFor(viewer: PagerViewer, page: ReaderPage): ImageUtil.Side =
    splitSideFor(viewer is L2RPagerViewer, page is InsertPage, viewer.config.dualPageInvert)

internal fun splitSideFor(leftToRight: Boolean, inserted: Boolean, inverted: Boolean): ImageUtil.Side =
    if (leftToRight xor inserted xor inverted) ImageUtil.Side.LEFT else ImageUtil.Side.RIGHT
