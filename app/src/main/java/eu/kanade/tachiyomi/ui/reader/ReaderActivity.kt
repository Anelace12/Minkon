package eu.kanade.tachiyomi.ui.reader

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.assist.AssistContent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.text.TextUtils
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Gravity
import android.view.ViewGroup
import android.widget.TextView
import android.widget.FrameLayout
import android.view.View.LAYER_TYPE_HARDWARE
import android.view.View.LAYER_TYPE_NONE
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.annotation.RequiresApi
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.Insets
import androidx.core.net.toUri
import androidx.core.transition.doOnEnd
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.google.android.material.transition.platform.MaterialContainerTransform
import com.hippo.unifile.UniFile
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.reader.ChapterListDialog
import eu.kanade.presentation.reader.DisplayRefreshHost
import eu.kanade.presentation.reader.OrientationSelectDialog
import eu.kanade.presentation.reader.ReaderContentOverlay
import eu.kanade.presentation.reader.ReaderPageActionsDialog
import eu.kanade.tachiyomi.ui.reader.setting.grayFilter
import eu.kanade.presentation.reader.ReaderHud
import eu.kanade.presentation.reader.collectHudLayout
import eu.kanade.presentation.reader.HudReading
import eu.kanade.presentation.reader.HudState
import eu.kanade.presentation.reader.ReaderPageDisplay
import eu.kanade.presentation.reader.ReadingModeSelectDialog
import eu.kanade.presentation.reader.settings.ReaderHudEditor
import eu.kanade.presentation.reader.appbars.ReaderAppBars
import eu.kanade.presentation.reader.components.ChapterNavigatorType
import eu.kanade.presentation.reader.settings.ReaderSettingsDialog
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.coil.TachiyomiImageDecoder
import eu.kanade.tachiyomi.data.coil.ReaderPageThumbnailRequest
import eu.kanade.tachiyomi.data.coil.thumbnailImageRequest
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.databinding.ReaderActivityBinding
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import app.mihonsy.komga.ui.KomgaMainActivity
import app.mihonsy.komga.ui.KomgaReaderLauncher
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.AddToLibraryFirst
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.Error
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel.SetAsCoverResult.Success
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaPageLoader
import eu.kanade.tachiyomi.ui.reader.loader.KomgaTransportException
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ReaderTheme
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import mihon.core.common.archive.ArchivePasswordException
import eu.kanade.tachiyomi.util.image.ToneCurveLut
import eu.kanade.tachiyomi.util.pdf.PdfPasswordException
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderProgressIndicator
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderNetworkPanel
import eu.kanade.tachiyomi.ui.reader.viewer.PaperPageTexture
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerConfig
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import coil3.imageLoader
import eu.kanade.tachiyomi.diagnostic.DiagLog
import eu.kanade.tachiyomi.util.system.EinkMotion
import eu.kanade.tachiyomi.util.system.isNightMode
import eu.kanade.tachiyomi.util.system.openInBrowser
import eu.kanade.tachiyomi.util.system.toShareIntent
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.view.setComposeContent
import eu.kanade.presentation.util.ifSourcesLoaded
import eu.kanade.tachiyomi.util.defaultReaderType
import eu.kanade.tachiyomi.util.mangaType
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import app.mihonsy.komga.data.KomgaNameCache
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.backup.KomihoSync
import app.mihonsy.komga.data.download.KomgaBookDownloader
import app.mihonsy.komga.data.download.KomgaDownloadStore
import app.mihonsy.komga.data.download.KomgaDownloadEvent
import app.mihonsy.komga.source.KomgaSource
import app.mihonsy.komga.data.withAppLanguage
import logcat.LogPriority
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.util.collectAsState
import app.mihonsy.komga.ui.KomgaSeriesActivity
import eu.kanade.domain.ui.UiPreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

class ReaderActivity : BaseActivity() {

    companion object {

        fun newIntent(
            context: Context,
            mangaId: Long?,
            chapterId: Long?,
            /* SY --> */
            page: Int? = null, /* SY <-- */
            returnToCaller: Boolean = false,
        ): Intent {
            return Intent(context, ReaderActivity::class.java).apply {
                putExtra("manga", mangaId)
                putExtra("chapter", chapterId)
                // SY -->
                putExtra("page", page)
                putExtra(EXTRA_RETURN_TO_CALLER, returnToCaller)
                // SY <--
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }

        /** Komiho: 退出阅读器时回到的 Komga 系列 id（仅 Komga 来源传入）。 */
        const val EXTRA_KOMGA_SERIES_ID = "komgaSeriesId"
        internal const val EXTRA_KOMGA_SHELF_OPEN = "komgaShelfOpen"
        private const val EXTRA_RETURN_TO_CALLER = "returnToCaller"

        /**
         * Komiho (2026-10-14): 双页配对「快照 / 恢复」的诊断 tag（导出的诊断日志里按它 grep）。
         *
         * 原先这里还有 `SHIFT_DOUBLE_PAGES` / `SHIFTED_PAGE_INDEX` / `SHIFTED_CHAP_INDEX` 三个常量，
         * 全仓无人引用（那套基于 Intent/SavedState 的持久化从未实现），随本次改动一并删除。
         */
        private const val KOMIHA_DOUBLE_PAGE_TAG = "KomihoDoublePage"
    }

    private val readerPreferences = Injekt.get<ReaderPreferences>()
    private val preferences = Injekt.get<BasePreferences>()

    lateinit var binding: ReaderActivityBinding

    val viewModel by viewModels<ReaderViewModel>()
    internal val hudEditorVisible = MutableStateFlow(false)
    private var assistUrl: String? = null

    // SY -->
    private val sourceManager = Injekt.get<SourceManager>()
    // SY <--

    /**
     * Configuration at reader level, like background color or forced orientation.
     */
    /**
     * Komiho: 阅读器继承 Mihon 的 BaseActivity（AppCompatActivity），其 attachBaseContext 只套了
     * prepareTabletUiContext，没有应用「应用语言」。本 fork 的应用语言由
     * [app.mihonsy.komga.data.withAppLanguage] 在 Context 上包装实现（见 KomgaBaseActivity），
     * 阅读器不套就会一直回退系统 locale（中文设备→锁死中文）。这里补上，与 Komga 其它界面一致。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.withAppLanguage())
    }

    private var config: ReaderConfig? = null

    private var menuToggleToast: Toast? = null
    private var readingModeToast: Toast? = null
    private val displayRefreshHost = DisplayRefreshHost()

    private val windowInsetsController by lazy { WindowInsetsControllerCompat(window, window.decorView) }

    private var loadingIndicator: ReaderProgressIndicator? = null
    private var komgaOpeningPanel: ReaderNetworkPanel? = null
    private var hudRefreshTrigger by mutableIntStateOf(0)
    private var customBrightnessJob: Job? = null

    // Komiho: 普通打开书籍（首图解码 / 图像增强）期间的纯文字提示，不含进度环，
    // 与缓存进度环（正在缓存）视觉区分，避免混淆。
    private var openingHint: TextView? = null
    private var komgaOpenedAt = 0L
    private var restoringReader = false
    private var openingKomgaChapter: ReaderChapter? = null
    private var openingResourceWatch: Job? = null
    private var openingFeedbackDrawn = false
    internal val isOpeningKomgaReader get() = komgaOpenedAt > 0L

    var isScrollingThroughPages = false
        private set

    /**
     * Called when the activity is created. Initializes the presenter and configuration.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        val createdAt = SystemClock.uptimeMillis()
        registerSecureActivity(this)
        // Komiho: E-Ink 关动画时 push/pop 转场归零（显式转场优先于主题窗口动画，
        // 盖不住，必须在这里判定）。
        val (pushEnter, pushExit) = EinkMotion.transitionRes(
            R.anim.shared_axis_x_push_enter,
            R.anim.shared_axis_x_push_exit,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, pushEnter, pushExit)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(pushEnter, pushExit)
        }

        // Komiho (2026-10-26): 系统栏完全透明。`enableEdgeToEdge()` 的默认样式会在导航栏底
        // 铺一层 scrim（浅色模式下是灰白），E-Ink 纯色档里那块灰底就是它 —— 内容区是纯色，
        // 栏位却更灰，边界很明显。这里两边都给透明，由内容自己透上来。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        windowInsetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        super.onCreate(savedInstanceState)

        if (eu.kanade.tachiyomi.util.system.IReaderPageRipple.isIReader) {
            lifecycleScope.launchIO {
                eu.kanade.tachiyomi.util.system.IReaderPageRipple.detect()
            }
        }

        binding = ReaderActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // Android can redeliver the original launch intent long after the process was killed.
        // The time in the background is not an opening delay, and the volume may have changed.
        val requestedAt = intent.getLongExtra(KomgaReaderLauncher.OPENED_AT, 0L)
        restoringReader = savedInstanceState != null && requestedAt > 0L
        komgaOpenedAt = if (restoringReader) createdAt else requestedAt
        if (isOpeningKomgaReader) showOpeningHint()
        binding.setComposeOverlay()

        if (viewModel.needsInit()) {
            val manga = intent.extras?.getLong("manga", -1) ?: -1L
            val chapter = intent.extras?.getLong("chapter", -1) ?: -1L
            // SY -->
            val page = intent.extras?.getInt("page", -1).takeUnless { it == -1 }
            // SY <--
            if (manga == -1L || chapter == -1L) {
                finish()
                return
            }
            NotificationReceiver.dismissNotification(this, manga.hashCode(), Notifications.ID_NEW_CHAPTERS)

            // The ViewModel owns loading across rotations. Only this activity's waiter is disposable.
            lifecycleScope.launch {
                val initResult = viewModel.init(
                    manga, chapter, page, fromKomgaShelf = intent.getBooleanExtra(EXTRA_KOMGA_SHELF_OPEN, false),
                )
                if (!isFinishing && !isDestroyed && !initResult.getOrDefault(false)) {
                    val exception = initResult.exceptionOrNull() ?: IllegalStateException("Unknown err")
                    // SY --> 加密本缺密码：弹输入框而非关闭阅读器
                    if (exception is ArchivePasswordException) {
                        viewModel.openArchivePasswordDialog()
                    } else if (exception is PdfPasswordException) {
                        viewModel.openPdfPasswordDialog(wrongPassword = exception.wrongPassword)
                    } else {
                        setInitialChapterError(exception)
                    }
                    // SY <--
                }
            }
        }

        config = ReaderConfig()
        observeKomgaResume(::moveToPageIndex)
        viewModel.komgaOpeningRecovery
            .onEach(::showKomgaOpeningRecovery)
            .launchIn(lifecycleScope)
        setMenuVisibility(viewModel.state.value.menuVisible)
        enableExhAutoScroll()
        // SY --> Komiho (issue #17): 内存吃紧时让出书库封面占用的内存（见函数注释）。
        trimCoverCacheIfTight()
        // SY <--

        // Finish when incognito mode is disabled
        preferences.incognitoMode.changes()
            .drop(1)
            .onEach { if (!it) finish() }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.isLoadingAdjacentChapter }
            .distinctUntilChanged()
            .onEach(::setProgressDialog)
            .launchIn(lifecycleScope)

        // SY --> Komiho: 非流化缓存进度（远程整本下载：PDF / WebDAV 回退）驱动加载指示器显示百分比。
        viewModel.chapterCacheProgress
            .onEach { p -> loadingIndicator?.let { if (p != null) it.setProgress((p * 100).toInt()) } }
            .launchIn(lifecycleScope)

        // Komiho: 整本缓存下载进行中，进度环下方显示「正在缓存」。文案一旦置位便持续保留至
        // 加载指示器被移除（章节就绪），避免快速下载时 set(true)+set(false) 同帧合并导致一闪而过不可见。
        viewModel.chapterCaching
            .onEach { caching ->
                if (caching) loadingIndicator?.setLabel(getString(R.string.loading_caching))
                if (isOpeningKomgaReader) {
                    openingHint?.visibility = if (caching) View.INVISIBLE else View.VISIBLE
                    loadingIndicator?.visibility = if (caching) View.VISIBLE else View.GONE
                }
            }
            .launchIn(lifecycleScope)

        // Komiho: 首图绘制完成（或出错）后收起「正在打开」提示。
        viewModel.chapterOpening
            .onEach { opening ->
                if (!opening && !isOpeningKomgaReader) hideOpeningHint()
            }
            .launchIn(lifecycleScope)
        // SY <--

        viewModel.state
            .map { it.manga }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { updateViewer() }
            .launchIn(lifecycleScope)

        viewModel.state
            .map { it.viewerChapters }
            .distinctUntilChanged()
            .filterNotNull()
            .onEach { chapters ->
                // Komiho (2026-09-24): 喂章节前先定阅读模式。本地目录 / 归档 / SMB·WebDAV 散图源
                // 在列页时就把页面置 Ready，而判定只读图片头，所以能在这里（viewer 尚未拿到任何页、
                // 还没解码）完成 —— 否则会「先按页漫把首页解码出来、再切条漫重建」，白解码一遍。
                // 内部只探已 Ready 的页且有预算上限，在线源会立即返回（不等待），不会拖首屏。
                val autoChanged = viewModel.preResolveAutoWebtoon(chapters.currChapter)
                // Both viewers apply requestedPage on first layout. A directory jump must not
                // briefly select and persist the old adapter offset in the new chapter.
                val directoryOpen = viewModel.consumeDirectoryOpen(chapters.currChapter)
                if (directoryOpen || autoChanged || installedViewerMode != viewModel.getMangaReadingMode()) {
                    updateViewer()
                }
                setOrientation(viewModel.getMangaOrientation())
                setChapters(chapters)
            }
            .launchIn(lifecycleScope)

        viewModel.eventFlow
            .onEach { event ->
                when (event) {
                    ReaderViewModel.Event.ReloadViewerChapters -> {
                        viewModel.state.value.viewerChapters?.let(::setChapters)
                    }

                    // MihonSY: 自动模式切换（内存生效）——按当前解析模式重建 viewer 并重喂章节
                    ReaderViewModel.Event.RecreateViewer -> {
                        updateViewer()
                        viewModel.state.value.viewerChapters?.let(::setChapters)
                    }

                    ReaderViewModel.Event.PageChanged -> {
                        displayRefreshHost.flash(this@ReaderActivity)
                    }

                    // Komiho: 同步拉到更靠后的进度 → 跟随跳页（是否该跳由 ViewModel 判断）。
                    is ReaderViewModel.Event.JumpToPage -> {
                        moveToPageIndex(event.page)
                    }

                    is ReaderViewModel.Event.SetOrientation -> {
                        setOrientation(event.orientation)
                    }

                    is ReaderViewModel.Event.SavedImage -> {
                        onSaveImageResult(event.result)
                    }

                    is ReaderViewModel.Event.ShareImage -> {
                        onShareImageResult(event.uri, event.page /* SY --> */, event.secondPage /* SY <-- */)
                    }

                    is ReaderViewModel.Event.CopyImage -> {
                        onCopyImageResult(event.uri)
                    }

                    is ReaderViewModel.Event.SetCoverResult -> {
                        onSetAsCoverResult(event.result)
                    }
                }
            }
            .launchIn(lifecycleScope)
        // Komiho: 同步完成后若远端进度更靠后，跟随跳页（守卫见 ReaderViewModel.maybeFollowRemoteProgress）。
        // 与 onResume 的那次检查互补：onResume 兜「同步早已完成」，这里兜「同步晚于恢复」。
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                KomihoSync.progressSynced.collect {
                    viewModel.maybeFollowRemoteProgress()
                }
            }
        }
    }

    // SY --> Komiho (issue #17): 阅读器是内存大头，进阅读器时按需让出书库封面占用的缓存。
    //
    // 书库 / 来源列表解码好的封面位图躺在 Coil 的 App 级内存缓存里（位图本身在 native 堆），
    // 进阅读器后既不显示、也不会自己释放，白白占着进程内存预算。这里不「每次必清」——
    // 那样每次退出阅读器回书库都要重新解码一屏封面；改成「首屏页图解码完成后看一眼余量，
    // 真的紧张才清一次」，内存宽裕时完全不动。
    //
    // 清的是解码后的位图层，磁盘缓存（komga_covers 等）不受影响：重新解码只需本地字节，
    // 不走网络、不重新取图。
    private fun trimCoverCacheIfTight() {
        // 走 IO 线程：`MemoryCache.clear()` 要逐个释放位图，条目多时在主线程上会有可见卡顿。
        lifecycleScope.launchIO {
            delay(READER_TRIM_DELAY_MS)
            val activityManager = getSystemService<ActivityManager>() ?: return@launchIO
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)
            val nativeAllocatedMb = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
            val availMb = memInfo.availMem / (1024L * 1024L)
            // 位图在 Android 8.0+ 位于 native 堆，用系统可用内存 + native 堆判定真实余量。
            if (!memInfo.lowMemory && availMb >= 384L && nativeAllocatedMb < 320L) return@launchIO
            val cache = applicationContext.imageLoader.memoryCache ?: return@launchIO
            cache.clear()
            DiagLog.i(
                "ReaderMem",
                "avail=${availMb}MB native=${nativeAllocatedMb}MB low=${memInfo.lowMemory}，已清理 Coil 内存缓存",
            )
        }
    }
    // SY <--

    private fun ReaderActivityBinding.setComposeOverlay(): Unit = composeOverlay.setComposeContent {
        val state by viewModel.state.collectAsState()
        val ui = remember { Injekt.get<UiPreferences>() }
        val einkMode by ui.einkMode.collectAsState()
        val colorDisplay by ui.einkColorDisplay.collectAsState()
        val hudLayout by remember(einkMode, colorDisplay) { readerPreferences.hud(einkMode, !colorDisplay) }.collectHudLayout()
        var hudEditorOpen by rememberSaveable { mutableStateOf(false) }
        SideEffect { hudEditorVisible.value = hudEditorOpen }
        val fullscreen by readerPreferences.fullscreen.collectAsState()
        val drawUnderCutout by readerPreferences.drawUnderCutout.collectAsState()
        val settingsScreenModel = remember {
            ReaderSettingsScreenModel(
                readerState = viewModel.state,
                modeAt = viewModel::modeAt,
                orientationAt = viewModel::orientationAt,
                inheritedModeAt = viewModel::inheritedModeAt,
                inheritedOrientationAt = viewModel::inheritedOrientationAt,
                setModeAt = viewModel::setModeAt,
                setOrientationAt = viewModel::setOrientationAt,
            )
        }

        val useMetadata by readerPreferences.readerTitleUseMetadata.collectAsState()
        val liveUpdatesOnEink by readerPreferences.readerHudLiveUpdatesOnEink.collectAsState()
        val manga = state.manga
        val comparison by viewModel.komgaResume.comparison.collectAsState()
        val bookmarkTarget = state.activeBookmarkPage
        val bookmarks = androidx.compose.runtime.key(bookmarkTarget?.chapterId) {
            val chapterId = bookmarkTarget?.chapterId
            if (chapterId == null) emptyList() else remember(chapterId) {
                viewModel.observeBookmarks(chapterId)
            }.collectAsState(initial = emptyList()).value
        }
        val chapter = state.currentChapter?.chapter
        val names = eu.kanade.presentation.reader.rememberReaderTitles(manga, chapter?.name, chapter?.url, chapter?.memo, useMetadata)
        val pageDisplay = remember(bookmarkTarget, state.currentPageEnd, state.totalPages) {
            if (bookmarkTarget == null) ReaderPageDisplay(-1, -1, -1)
            else ReaderPageDisplay(state.currentPage, state.currentPageEnd, state.totalPages)
        }
        val hudState = remember { HudState() }
        val hudReading = remember(names, pageDisplay, manga?.source, useMetadata) {
            HudReading(
                names.series.orEmpty(), names.book.orEmpty(), pageDisplay,
                komgaMetadata = manga?.source == KomgaSource.ID && useMetadata,
                state = hudState,
            )
        }
        val hudPreview = hudReading.takeIf { bookmarkTarget != null }
        Box(modifier = Modifier.fillMaxSize()) {
            ReaderHud(
                layout = hudLayout,
                reading = hudReading,
                fullscreen = fullscreen,
                drawUnderCutout = drawUnderCutout,
                // Dialogs can bring back the system bars. Keep the page inset, but don't draw
                // a second clock or put the page counter under the navigation gesture handle.
                show = !state.menuVisible && state.dialog == null && !hudEditorOpen && comparison == null && bookmarkTarget != null,
                eink = einkMode,
                liveUpdatesOnEink = liveUpdatesOnEink,
                refreshTrigger = hudRefreshTrigger,
                onBandsChanged = { top, bottom ->
                    if (top != hudTop || bottom != hudBottom) {
                        hudTop = top
                        hudBottom = bottom
                        updateViewerInset(fullscreen, drawUnderCutout)
                    }
                },
            )

            ContentOverlay(state = state)

            // The editor has a solid white sheet on E Ink. A half-exposed toolbar behind its
            // upper edge looks actionable even though the modal already handles input.
            if (!hudEditorOpen) {
                // Discard open previews and jump inputs even if both books have the same page count.
                androidx.compose.runtime.key(chapter?.id) {
                    AppBars(
                        state = state,
                        names = names,
                        pageDisplay = pageDisplay,
                        einkMode = einkMode,
                        bookmarkTarget = bookmarkTarget,
                        bookmarked = bookmarks.any { it.page == bookmarkTarget?.index },
                        onEditHud = { hudEditorOpen = true },
                    )
                }
            }
        }

        if (hudEditorOpen) {
            ReaderHudEditor(readerPreferences, einkMode, hudPreview, onDismissRequest = { hudEditorOpen = false })
        }

        if (!hudEditorOpen && state.dialog == null && !state.menuVisible) {
            comparison?.let { KomgaResumeDialog(it) }
        }

        val onDismissRequest = viewModel::closeDialog
        when (state.dialog) {
            is ReaderViewModel.Dialog.Loading -> {
                AlertDialog(
                    onDismissRequest = {},
                    confirmButton = {},
                    text = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Komiho: E-Ink 关动画 → 不转圈（无限动画盖不住），画静态环。
                            if (EinkMotion.isAnimationOff) {
                                CircularProgressIndicator(progress = { 0.25f })
                            } else {
                                CircularProgressIndicator()
                            }
                            Text(stringResource(MR.strings.loading))
                        }
                    },
                )
            }

            is ReaderViewModel.Dialog.Settings -> {
                // Komiho: 设置窗口打开期间延迟图像属性刷新，关闭时一次性重建（连续改增强/缩放不逐次重建）。
                DisposableEffect(Unit) {
                    viewModel.state.value.viewer?.deferImagePropertyRefresh()
                    onDispose {
                        viewModel.state.value.viewer?.flushImagePropertyRefresh()
                    }
                }
                ReaderSettingsDialog(
                    hudPreview = hudPreview,
                    onDismissRequest = {
                        onDismissRequest()
                        setMenuVisibility(true)
                    },
                    onMenuVisibilityChange = viewModel::showMenus,
                    screenModel = settingsScreenModel,
                    capture = {
                        check(viewModel.state.value.activeBookmarkPage != null) { getString(R.string.bench_capture_failed) }
                        eu.kanade.tachiyomi.ui.reader.benchmark.captureReaderViewport(
                            window, binding.viewerContainer, binding.composeOverlay, binding.navigationOverlay,
                        )
                    },
                )
            }

            is ReaderViewModel.Dialog.ReadingModeSelect -> {
                ReadingModeSelectDialog(
                    onDismissRequest = onDismissRequest,
                    screenModel = settingsScreenModel,
                    onChange = { stringRes ->
                        menuToggleToast?.cancel()
                        if (!readerPreferences.showReadingMode.get()) {
                            menuToggleToast = toast(stringRes)
                        }
                    },
                )
            }

            is ReaderViewModel.Dialog.OrientationModeSelect -> {
                OrientationSelectDialog(
                    onDismissRequest = onDismissRequest,
                    screenModel = settingsScreenModel,
                    onChange = { stringRes ->
                        menuToggleToast?.cancel()
                        menuToggleToast = toast(stringRes)
                    },
                )
            }

            is ReaderViewModel.Dialog.PageActions -> {
                ReaderPageActionsDialog(
                    onDismissRequest = onDismissRequest,
                    onSetAsCover = viewModel::setAsCover,
                    onShare = viewModel::shareImage,
                    onSave = viewModel::saveImage,
                    onShareCombined = viewModel::shareImages,
                    onSaveCombined = viewModel::saveImages,
                    hasExtraPage = (state.dialog as? ReaderViewModel.Dialog.PageActions)?.extraPage != null,
                )
            }

            // SY --> Komiho: 加密归档密码输入框
            is ReaderViewModel.Dialog.ArchivePassword -> {
                val wrongPassword = (state.dialog as ReaderViewModel.Dialog.ArchivePassword).wrongPassword
                var password by remember { mutableStateOf("") }
                AlertDialog(
                    onDismissRequest = {
                        viewModel.closeDialog()
                        finish()
                    },
                    title = { Text(stringResource(MR.strings.archive_password_prompt)) },
                    text = {
                        Column {
                            if (wrongPassword) {
                                Text(
                                    stringResource(MR.strings.password_incorrect),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(stringResource(MR.strings.password_label)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    autoCorrect = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (password.isNotBlank()) viewModel.submitArchivePassword(password)
                                    },
                                ),
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = password.isNotBlank(),
                            onClick = { viewModel.submitArchivePassword(password) },
                        ) {
                            Text(stringResource(MR.strings.action_ok))
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                viewModel.closeDialog()
                                finish()
                            },
                        ) {
                            Text(stringResource(MR.strings.action_cancel))
                        }
                    },
                )
            }
            // SY <--

            // SY --> Komiho: 加密 PDF 密码输入框
            is ReaderViewModel.Dialog.PdfPassword -> {
                val dialogState = state.dialog as ReaderViewModel.Dialog.PdfPassword
                var password by remember { mutableStateOf("") }
                AlertDialog(
                    onDismissRequest = {
                        viewModel.closeDialog()
                        finish()
                    },
                    title = { Text(stringResource(MR.strings.pdf_password_prompt)) },
                    text = {
                        Column {
                            if (dialogState.wrongPassword) {
                                Text(
                                    stringResource(MR.strings.password_incorrect),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it },
                                label = { Text(stringResource(MR.strings.password_label)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    autoCorrect = false,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (password.isNotBlank()) viewModel.submitPdfPassword(password)
                                    },
                                ),
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            enabled = password.isNotBlank(),
                            onClick = { viewModel.submitPdfPassword(password) },
                        ) {
                            Text(stringResource(MR.strings.action_ok))
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                viewModel.closeDialog()
                                finish()
                            },
                        ) {
                            Text(stringResource(MR.strings.action_cancel))
                        }
                    },
                )
            }
            // SY <--

            is ReaderViewModel.Dialog.ChapterList -> {
                var chapters by remember(state.chapterListRevision, state.currentChapter?.chapter?.id, state.bookmarkPage) {
                    mutableStateOf(viewModel.getChapters())
                }
                ChapterListDialog(
                    onDismissRequest = onDismissRequest,
                    screenModel = settingsScreenModel,
                    chapters = chapters,
                    onClickChapter = {
                        viewModel.loadNewChapterFromDialog(it)
                        onDismissRequest()
                    },
                    onBookmark = { chapter ->
                        viewModel.toggleBookmark(chapter.id, !chapter.bookmark)
                        chapters = chapters.map {
                            if (it.chapter.id == chapter.id) {
                                it.copy(chapter = chapter.copy(bookmark = !chapter.bookmark))
                            } else {
                                it
                            }
                        }
                    },
                    onDownloadClick = label@{ chapter, replacing ->
                        val manga = viewModel.manga ?: return@label
                        if (manga.source != KomgaSource.ID) return@label
                        val bookId = chapter.url.removePrefix(KomgaSource.BOOK_URL_PREFIX).substringAfterLast('/')
                        val seriesId = manga.url.removePrefix(KomgaSource.SERIES_URL_PREFIX).substringAfterLast('/')
                        val seriesName = manga.title
                        val client = KomgaSource(applicationContext).forUrlOrNull(chapter.url)?.apiClient()
                        if (client == null) {
                            toast(stringResource(MR.strings.source_not_installed, "Komga"))
                            return@label
                        }
                        val downloader = KomgaBookDownloader(
                            client,
                            KomgaDownloadStore(this@ReaderActivity, client.readerScope),
                        )
                        lifecycleScope.launch {
                            android.widget.Toast.makeText(
                                this@ReaderActivity,
                                getString(R.string.download_started_single, chapter.name),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                            downloader.downloadBook(
                                bookId = bookId,
                                seriesName = seriesName,
                                seriesId = seriesId,
                                bookName = chapter.name,
                                number = 0,
                                coverUrl = client.seriesThumbnailUrl(seriesId),
                                replacing = replacing,
                            ).collect { ev ->
                                when (ev) {
                                    is KomgaDownloadEvent.Completed ->
                                        android.widget.Toast.makeText(
                                            this@ReaderActivity,
                                            getString(R.string.download_complete),
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    is KomgaDownloadEvent.Error ->
                                        android.widget.Toast.makeText(
                                            this@ReaderActivity,
                                            getString(R.string.download_failed, getString(ev.reason)),
                                            android.widget.Toast.LENGTH_LONG,
                                        ).show()
                                    else -> {}
                                }
                            }
                        }
                    },
                    state.dateRelativeTime,
                )
            }
            // SY --> Komiho: 阅读器内按页书签列表
            is ReaderViewModel.Dialog.Bookmarks -> {
                ReaderBookmarksDialog(
                    target = bookmarkTarget,
                    totalPages = state.totalPages,
                    bookmarks = bookmarks,
                    onAdd = viewModel::addBookmark,
                    onRemove = viewModel::removeBookmark,
                    onJump = { item ->
                        if (item.chapterId == bookmarkTarget?.chapterId &&
                            viewModel.state.value.canJumpFrom(bookmarkTarget, item.page)
                        ) {
                            moveToPageIndex(item.page)
                            onDismissRequest()
                        }
                    },
                    onDismissRequest = onDismissRequest,
                )
            }
            // SY -->
            ReaderViewModel.Dialog.AutoScrollHelp -> AlertDialog(
                onDismissRequest = onDismissRequest,
                confirmButton = {
                    TextButton(onClick = onDismissRequest) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                },
                title = { Text(text = stringResource(SYMR.strings.eh_autoscroll_help)) },
                text = { Text(text = stringResource(SYMR.strings.eh_autoscroll_help_message)) },
            )

            ReaderViewModel.Dialog.BoostPageHelp -> AlertDialog(
                onDismissRequest = onDismissRequest,
                confirmButton = {
                    TextButton(onClick = onDismissRequest) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                },
                title = { Text(text = stringResource(SYMR.strings.eh_boost_page_help)) },
                text = { Text(text = stringResource(SYMR.strings.eh_boost_page_help_message)) },
            )

            ReaderViewModel.Dialog.RetryAllHelp -> AlertDialog(
                onDismissRequest = onDismissRequest,
                confirmButton = {
                    TextButton(onClick = onDismissRequest) {
                        Text(text = stringResource(MR.strings.action_ok))
                    }
                },
                title = { Text(text = stringResource(SYMR.strings.eh_retry_all_help)) },
                text = { Text(text = stringResource(SYMR.strings.eh_retry_all_help_message)) },
            )
            // SY <--
            null -> {}
        }
    }

    /**
     * Called when the activity is destroyed. Cleans up the viewer, configuration and any view.
     */
    override fun onDestroy() {
        super.onDestroy()
        customBrightnessJob?.cancel()
        customBrightnessJob = null
        val viewer = viewModel.state.value.viewer
        viewer?.destroy()
        viewModel.clearViewerReference(viewer)
        if (this::binding.isInitialized) {
            binding.viewerContainer.setLayerType(LAYER_TYPE_NONE, null)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                binding.viewerContainer.setRenderEffect(null)
            }
            binding.viewerContainer.removeAllViews()
        }
        config?.clearGamma()
        config = null
        menuToggleToast?.cancel()
        readingModeToast?.cancel()
    }

    override fun onStart() {
        super.onStart()
        viewModel.setReaderPrefetchPaused(false)
        (viewModel.state.value.viewer as? WebtoonViewer)?.resumeQueuedPages()
    }

    override fun onStop() {
        viewModel.setReaderPrefetchPaused(true)
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        (viewModel.state.value.viewer as? PagerViewer)?.trimMemory(level)
    }

    override fun onPause() {
        viewModel.setKomgaReaderForeground(false)
        viewModel.updateHistory()
        // Komiho: 息屏 / 切后台也要推一次进度（onCleared 只在真正退出时才走）。
        // updateHistory 是异步的，KomihoSync 那边对「章节阅读后」有 2 秒延迟等它落库。
        viewModel.syncReadingProgress()
        super.onPause()
    }

    /**
     * Set menu visibility again on activity resume to apply immersive mode again if needed.
     * Helps with rotations.
     */
    override fun onResume() {
        super.onResume()
        hudRefreshTrigger++
        viewModel.setKomgaReaderForeground(true)
        viewModel.restartReadTimer()
        setMenuVisibility(viewModel.state.value.menuVisible)
        // Komiho: 回到前台时检查一次远端是否已有更靠后的进度（多设备场景：
        // 同步通常在本 Activity 恢复前就完成了，光等 progressSynced 信号会错过）。
        viewModel.maybeFollowRemoteProgress()
    }

    /**
     * Called when the window focus changes. It sets the menu visibility to the last known state
     * to apply immersive mode again if needed.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            setMenuVisibility(viewModel.state.value.menuVisible)
        }
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        assistUrl?.let { outContent.webUri = it.toUri() }
    }

    /**
     * Called when the user clicks the back key or the button on the toolbar. The call is
     * delegated to the presenter.
     */
    override fun finish() {
        viewModel.onActivityFinish()
        if (!intent.getBooleanExtra(EXTRA_RETURN_TO_CALLER, false)) {
            openKomgaSeriesOnExit()
        }
        super.finish()
        val (popEnter, popExit) = EinkMotion.transitionRes(
            R.anim.shared_axis_x_pop_enter,
            R.anim.shared_axis_x_pop_exit,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, popEnter, popExit)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(popEnter, popExit)
        }
    }

    private fun openKomgaSeriesOnExit() {
        val seriesId = intent.getStringExtra(EXTRA_KOMGA_SERIES_ID)?.takeIf { it.isNotBlank() }
            ?: viewModel.manga?.url
                ?.takeIf { it.startsWith(KomgaSource.SERIES_URL_PREFIX) }
                ?.removePrefix(KomgaSource.SERIES_URL_PREFIX)?.substringAfterLast('/')
        seriesId?.takeIf { it.isNotBlank() }?.let { id ->
            // A restored reader may be the last activity from an account that is no longer active.
            val account = intent.getStringExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT)
                ?: viewModel.manga?.url?.takeIf { it.startsWith(KomgaSource.SERIES_URL_PREFIX) }
                    ?.removePrefix(KomgaSource.SERIES_URL_PREFIX)?.substringBefore('/', "")
                    ?.takeIf { it.isNotBlank() }
            startActivity(
                Intent(this, KomgaSeriesActivity::class.java)
                    .putExtra("seriesId", id)
                    .putExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT, account)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_N) {
            loadNextChapter()
            return true
        } else if (keyCode == KeyEvent.KEYCODE_P) {
            loadPreviousChapter()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * Dispatches a key event. If the viewer doesn't handle it, call the default implementation.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = viewModel.state.value.viewer?.handleKeyEvent(event) ?: false
        return handled || super.dispatchKeyEvent(event)
    }

    /**
     * Dispatches a generic motion event. If the viewer doesn't handle it, call the default
     * implementation.
     */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val handled = viewModel.state.value.viewer?.handleGenericMotionEvent(event) ?: false
        return handled || super.dispatchGenericMotionEvent(event)
    }

    @Composable
    private fun ContentOverlay(state: ReaderViewModel.State) {
        val flashOnPageChange by readerPreferences.flashOnPageChange.collectAsState()

        val mono = eu.kanade.presentation.reader.settings.monochromeEinkActive()
        val enabledPref = remember(mono) {
            if (mono) readerPreferences.monochromeFilterEnabled() else readerPreferences.colorFilter
        }
        val valuePref = remember(mono) {
            if (mono) readerPreferences.monochromeFilterValue() else readerPreferences.colorFilterValue
        }
        val colorOverlayEnabled by enabledPref.collectAsState()
        val colorOverlay by valuePref.collectAsState()
        val colorOverlayMode by readerPreferences.colorFilterMode.collectAsState()
        val colorOverlayBlendMode = if (mono) null else ReaderPreferences.ColorFilterMode.getOrNull(colorOverlayMode)?.second

        ReaderContentOverlay(
            brightness = state.brightnessOverlayValue,
            color = (if (mono) grayFilter(colorOverlay) else colorOverlay).takeIf { colorOverlayEnabled },
            colorBlendMode = colorOverlayBlendMode,
        )

        if (flashOnPageChange || displayRefreshHost.currentDisplayRefresh) {
            DisplayRefreshHost(hostState = displayRefreshHost)
        }
    }

    @Composable
    private fun AppBars(
        state: ReaderViewModel.State,
        names: KomgaNameCache.ReaderTitles,
        pageDisplay: ReaderPageDisplay,
        einkMode: Boolean,
        bookmarkTarget: ReaderViewModel.BookmarkPage?,
        bookmarked: Boolean,
        onEditHud: () -> Unit,
    ) {
        if (!ifSourcesLoaded()) {
            return
        }

        // SY: Komga 内部 scheme 源无真实网页地址，隐藏 WebView/浏览器/分享 三类辅助按钮
        val readerSource = viewModel.getSource()
        val isHttpSource = readerSource is HttpSource && readerSource.id != KomgaSource.ID

        val cropBorderPaged by readerPreferences.cropBorders.collectAsState()
        val cropBorderWebtoon by readerPreferences.cropBordersWebtoon.collectAsState()
        val readingMode = viewModel.getMangaReadingMode()
        val effectiveMode = ReadingMode.fromPreference(readingMode)
        val isPagerType = ReadingMode.isPagerType(readingMode)

        // SY -->
        val isWebtoon = effectiveMode == ReadingMode.WEBTOON
        val cropBorderContinuousVertical by readerPreferences.cropBordersContinuousVertical.collectAsState()
        val cropEnabled = if (isPagerType) {
            cropBorderPaged
        } else if (isWebtoon) {
            cropBorderWebtoon
        } else {
            cropBorderContinuousVertical
        }
        val readerBottomButtons by remember {
            readerPreferences.readerBottomButtons.changes()
        }.collectAsState(emptySet())
        val dualPageSplitPaged by readerPreferences.dualPageSplitPaged.collectAsState()
        // SY <--

        val verticalNavigatorModes by readerPreferences.verticalNavigator.collectAsState()
        val verticalNavigator = verticalNavigatorModes.contains(effectiveMode)
        val verticalNavigatorOnLeft by readerPreferences.verticalNavigatorOnLeft.collectAsState()
        val verticalNavigatorHeight by readerPreferences.verticalNavigatorHeight.collectAsState()

        // Streamed Komga books use the server's thumbnails. Local and downloaded
        // books and other sources generate thumbnails through their page loader.
        val prefs = remember { KomgaPreferences(applicationContext) }
        val bubbleEnabled = prefs.readerProgressBubbleEnabled
        val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val bookUrl = state.currentChapter?.chapter?.url
        val pageLoader = state.currentChapter?.pageLoader
        val pages = state.currentChapter?.pages
        val thumbnailModelForPage: ((Int) -> Any?)? = remember(
            bookUrl,
            readerSource?.id,
            pageLoader,
            pages,
            bubbleEnabled,
        ) {
            if (!bubbleEnabled || bookUrl == null || pageLoader == null || pages == null) {
                null
            } else if (readerSource is KomgaSource && !pageLoader.isLocal) {
                val client = runCatching { readerSource.forUrl(bookUrl).apiClient() }.getOrNull()
                    ?: return@remember null
                val bookId = bookUrl.substringAfterLast('/')
                val model: (Int) -> Any = { page ->
                    client.thumbnailImageRequest(applicationContext, client.pageThumbnailUrl(bookId, page + 1))
                }
                model
            } else {
                val model: (Int) -> Any? = { page ->
                    pages.getOrNull(page)?.let {
                        ReaderPageThumbnailRequest(
                            key = "$bookUrl#$page",
                            pageLoader = pageLoader,
                            readerPage = it,
                        )
                    }
                }
                model
            }
        }
        val thumbnailCount = if (thumbnailModelForPage != null) (if (isLandscape) 4 else 3) else 0
        // SY <--

        val toolsExpanded = state.menuVisible && state.ehUtilsVisible
        val canRetryPages = if (
            toolsExpanded && !pages.isNullOrEmpty() && pageLoader?.isRecycled == false &&
            (pageLoader is HttpPageLoader || pageLoader is KomgaPageLoader)
        ) {
            val retryable by remember(pages) {
                combine(pages.map { it.statusFlow }) { statuses -> statuses.any { it is Page.State.Error } }
                    .distinctUntilChanged()
            }.collectAsState(pages.any { it.status is Page.State.Error })
            retryable
        } else {
            false
        }
        val boostPage = if (toolsExpanded && pageLoader is HttpPageLoader && !pageLoader.isRecycled) {
            exhCurrentPage()
        } else {
            null
        }
        val canBoostPage = if (boostPage != null) {
            val status by boostPage.statusFlow.collectAsState()
            status == Page.State.Queue
        } else {
            false
        }

        val sync = menuSync(state)
        val resumeAction: (() -> Unit)? = if (bookUrl == null || sync?.enabled != true) null else fun() {
            val current = viewModel.state.value
            if (!current.menuVisible || current.currentChapter?.chapter?.url != bookUrl ||
                current.isLoadingAdjacentChapter || viewModel.komgaResumeBook.value != bookUrl
            ) return
            val session = viewModel.komgaResume
            if (sync == ReaderMenuSync.Review) {
                viewModel.cancelServerPage()
                session.reopen(bookUrl)
                hideMenu()
            } else if (viewModel.isKomgaNetworkConnected && session.retrying.value == null) {
                session.retry.value = KomgaResumeSession.Retry(bookUrl, upload = sync != ReaderMenuSync.RetryCheck)
            }
        }
        ReaderAppBars(
            visible = state.menuVisible,
            onReviewProgress = resumeAction,
            progressLabel = sync?.let { getString(it.label) },

            mangaTitle = names.series,
            chapterTitle = names.book,
            navigateUp = onBackPressedDispatcher::onBackPressed,
            onClickTopAppBar = ::openMangaScreen,
            bookmarked = bookmarked,
            onToggleBookmarked = bookmarkTarget?.let { target -> { viewModel.toggleBookmarkAtCurrentPage(target) } },
            // SY --> Komiho: 长按书签按钮打开列表
            onOpenBookmarks = viewModel::openBookmarksDialog,
            // SY <--
            onOpenInWebView = ::openChapterInWebView.takeIf { isHttpSource },
            onOpenInBrowser = ::openChapterInBrowser.takeIf { isHttpSource },
            onShare = ::shareChapter.takeIf { isHttpSource },

            chapterNavigatorType = if (!verticalNavigator) {
                if (state.viewer is R2LPagerViewer) {
                    ChapterNavigatorType.HORIZONTAL_RTL
                } else {
                    ChapterNavigatorType.HORIZONTAL_LTR
                }
            } else {
                if (verticalNavigatorOnLeft) {
                    ChapterNavigatorType.VERTICAL_LEFT
                } else {
                    ChapterNavigatorType.VERTICAL_RIGHT
                }
            },
            verticalNavigatorHeight = verticalNavigatorHeight / 100f,
            onNextChapter = ::loadNextChapter,
            enabledNext = state.viewerChapters?.nextChapter != null,
            onPreviousChapter = ::loadPreviousChapter,
            enabledPrevious = state.viewerChapters?.prevChapter != null,
            pageDisplay = pageDisplay,
            onPageIndexChange = { index ->
                if (viewModel.state.value.canJumpFrom(bookmarkTarget, index)) {
                    // ViewPager selects during setCurrentItem. Loading or drawing may never
                    // finish, and the navigator may already be off screen by then.
                    isScrollingThroughPages = true
                    try {
                        moveToPageIndex(index)
                    } finally {
                        isScrollingThroughPages = false
                    }
                }
            },

            readingMode = ReadingMode.fromPreference(
                viewModel.getMangaReadingMode(resolveDefault = false),
            ),
            onClickReadingMode = viewModel::openReadingModeSelectDialog,
            orientation = ReaderOrientation.fromPreference(
                viewModel.getMangaOrientation(resolveDefault = false),
            ),
            onClickOrientation = viewModel::openOrientationModeSelectDialog,
            cropEnabled = cropEnabled,
            onClickCropBorder = {
                val enabled = viewModel.toggleCropBorders()
                menuToggleToast?.cancel()
                menuToggleToast = toast(if (enabled) MR.strings.on else MR.strings.off)
            },
            onClickSettings = viewModel::openSettingsDialog,
            onEditHud = onEditHud,
            onFullRefresh = { displayRefreshHost.flashNow(this@ReaderActivity) }.takeIf { einkMode },
            // SY -->
            isExhToolsVisible = state.ehUtilsVisible,
            onSetExhUtilsVisibility = viewModel::showEhUtils,
            isAutoScroll = state.autoScroll,
            isAutoScrollEnabled = state.isAutoScrollEnabled,
            onToggleAutoscroll = viewModel::toggleAutoScroll,
            autoScrollFrequency = state.ehAutoscrollFreq,
            onSetAutoScrollFrequency = viewModel::setAutoScrollFrequency,
            onClickAutoScrollHelp = viewModel::openAutoScrollHelpDialog,
            onClickRetryAll = ::exhRetryAll.takeIf { canRetryPages },
            onClickRetryAllHelp = viewModel::openRetryAllHelp,
            onClickBoostPage = ::exhBoostPage.takeIf { canBoostPage },
            onClickBoostPageHelp = viewModel::openBoostPageHelp,
            // SY --> Komiho: 缩略图条数量（0–5，0 = 关闭）
            thumbnailCount = thumbnailCount,
            // SY <--
            // SY --> Komiho: 进度气泡缩略图数据模型提供器
            thumbnailModelForPage = thumbnailModelForPage,
            // SY <--
            enabledButtons = readerBottomButtons,
            currentReadingMode = effectiveMode,
            dualPageSplitEnabled = dualPageSplitPaged,
            doublePages = state.doublePages,
            onClickChapterList = viewModel::openChapterListDialog,
            onClickPageLayout = {
                if (readerPreferences.pageLayout.get() == PagerConfig.PageLayout.AUTOMATIC) {
                    (viewModel.state.value.viewer as? PagerViewer)?.config?.let { config ->
                        config.doublePages = !config.doublePages
                        reloadChapters(config.doublePages, true)
                    }
                } else {
                    readerPreferences.pageLayout.set(1 - readerPreferences.pageLayout.get())
                }
            },
            onClickShiftPage = ::shiftDoublePages,
            // SY <--
        )
    }

    private fun enableExhAutoScroll() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                var smoothTurn: android.animation.Animator? = null
                runReaderAutoScroll(
                    readerPreferences.autoscrollInterval.changes().map { it.toDouble().seconds },
                    combine(viewModel.state, viewModel.komgaResume.comparison) { state, comparison ->
                        state.autoScroll && !state.menuVisible && comparison == null
                    }.distinctUntilChanged(),
                    onPaused = { smoothTurn?.cancel(); smoothTurn = null },
                ) { interval ->
                    when (val viewer = viewModel.state.value.viewer) {
                        is PagerViewer -> viewer.moveToNext()
                        is WebtoonViewer -> {
                            if (readerPreferences.smoothAutoScroll.get()) {
                                smoothTurn = viewer.linearScroll(interval)
                            } else {
                                viewer.scrollDown()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun exhRetryAll() {
        val chapter = viewModel.state.value.currentChapter ?: return
        val loader = chapter.pageLoader ?: return
        if (loader.isRecycled || (loader !is HttpPageLoader && loader !is KomgaPageLoader)) return
        val currentIndex = exhCurrentPage()?.index
        val failedPages = chapter.pages.orEmpty().filter { it.status is Page.State.Error }
        failedPages.forEach { page ->
            if (loader is HttpPageLoader && page.index == currentIndex) {
                page.status = Page.State.Queue
                loader.boostPage(page)
            } else {
                loader.retryPage(page)
            }
        }

        val retried = failedPages.size
        toast(pluralStringResource(SYMR.plurals.eh_retry_toast, retried, retried))
    }

    private fun exhBoostPage() {
        val page = exhCurrentPage() ?: return
        val loader = page.chapter.pageLoader as? HttpPageLoader ?: return
        if (loader.isRecycled || page.status != Page.State.Queue) return
        loader.boostPage(page)
        toast(SYMR.strings.eh_boost_boosted)
    }

    private fun exhCurrentPage(): ReaderPage? {
        val state = viewModel.state.value
        val page = when (val viewer = state.viewer) {
            is PagerViewer -> viewer.currentPage as? ReaderPage
            is WebtoonViewer -> viewer.currentPage as? ReaderPage
            else -> null
        } ?: return null
        val chapter = state.currentChapter?.takeIf { it === page.chapter } ?: return null
        return chapter.pages?.getOrNull(page.index)
    }

    fun reloadChapters(doublePages: Boolean, force: Boolean = false) {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        viewer.updateShifting()
        if (!force && viewer.config.autoDoublePages) {
            setDoublePageMode(viewer)
        } else {
            viewer.config.doublePages = doublePages
            viewModel.setDoublePages(viewer.config.doublePages)
        }
        // Komiho (2026-10-14): 「从单页切到双页时，当前页应当是跨页的第一页」这句原来的实现用的是
        // **1 基**的 `state.currentPage`（`updateChapterProgress` 里写的是 `pageIndex + 1`），与对齐
        // 函数（0 基 `requestedPage`）相差一页 —— 会把当前页配到跨页第二位。现在两处共用同一实现，
        // 公式只有一份；单页模式由对齐函数自身提前返回。
        alignDoublePageShiftToCurrentPage(viewer)
        viewModel.state.value.viewerChapters?.let {
            viewer.setChaptersDoubleShift(it)
        }
    }

    private fun setDoublePageMode(viewer: PagerViewer) {
        val currentOrientation = resources.configuration.orientation
        viewer.config.doublePages = currentOrientation == Configuration.ORIENTATION_LANDSCAPE
        viewModel.setDoublePages(viewer.config.doublePages)
    }

    private fun shiftDoublePages() {
        val viewer = viewModel.state.value.viewer as? PagerViewer ?: return
        viewer.config.let { config ->
            config.shiftDoublePage = !config.shiftDoublePage
            viewModel.state.value.viewerChapters?.let {
                viewer.updateShifting()
                viewer.setChaptersDoubleShift(it)
                invalidateOptionsMenu()
            }
        }
    }

    /**
     * Komiho (2026-10-14): 把双页配对对齐到**当前跨页的第一页**（幂等，可重复调用）。
     *
     * 为什么是「现算」而不是「记住离开时的状态」：上一版做法记录 `adapter.pageToShift`（只有
     * `updateShifting()` 会写，即手动切布局 / 手动「位移一页」时）与当时的 `shiftDoublePage`，
     * 但**翻页不会更新它们** —— 翻过几跨之后记录就过期，原样写回反而把当前页配到跨页第二位
     * （实机表现：双页里跳了下一页、旋转回来还是上一页）；而且每转一次都重放同一份过期状态，
     * 偏差会累积。改成从当前位置推导后，结果是位置的纯函数，反复旋转不会漂移。
     *
     * 推导（与手动「位移一页」按钮同类语义：把整本按当前页对齐，故对已手动对齐的书不会回退 ——
     * 那类书每一跨首页的奇偶一致，现算值与手动值相同）：
     * - 锚点 = 当前跨页第一页 = `currChapter.pages[requestedPage]`
     *   （双页下 `PagerViewer.onPageChange` 用 `joinedItems[i].first` 上报，`requestedPage` 就是它）；
     * - `shift = (requestedPage + 它之前的整页/孤立页数) % 2 != 0`
     *   —— 默认配对是 (0,1),(2,3)…（偶数页在跨页首位），shift 把配对整体错开一页，所以「有效
     *   序号为奇」时才需要 shift；整页/孤立页各自独占一跨，用计数补偿。
     *
     * 单页模式直接返回（`PagerConfig` 的不变量：`doublePages == false` 时 `shiftDoublePage` 无意义）；
     * 页码还没就绪（`requestedPage < 0`）也返回。`shiftDoublePage` 属布局，**不要**加进
     * `PagerConfig.imageFingerprint()`。
     */
    private fun alignDoublePageShiftToCurrentPage(viewer: PagerViewer) {
        if (!viewer.config.doublePages) return
        val chapter = viewModel.state.value.viewerChapters?.currChapter ?: return
        val pages = chapter.pages ?: return
        val requested = chapter.requestedPage
        if (requested < 0) return
        val anchor = pages.getOrNull(requested)
        val fullBefore = pages.take(requested).count { it.fullPage || it.isolatedPage }
        viewer.config.shiftDoublePage = (requested + fullBefore) % 2 != 0
        anchor?.let { viewer.updateShifting(it) }
        DiagLog.d(
            KOMIHA_DOUBLE_PAGE_TAG,
            "align requested=$requested/${pages.size} fullBefore=$fullBefore " +
                "shift=${viewer.config.shiftDoublePage} anchor=${anchor?.index ?: "-"}",
        )
    }
// EXH <--

    /**
     * Sets the visibility of the menu according to [visible].
     */
    private fun setMenuVisibility(visible: Boolean) {
        hudRefreshTrigger++
        viewModel.showMenus(visible)
        (viewModel.state.value.viewer as? PagerViewer)?.onReaderMenuVisibilityChanged(visible)
        if (visible) {
            windowInsetsController.show(WindowInsetsCompat.Type.systemBars())
        } else if (readerPreferences.fullscreen.get()) {
            windowInsetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /**
     * Called from the presenter when a manga is ready. Used to instantiate the appropriate viewer.
     */
    private var installedViewerMode: Int? = null

    private fun updateViewer() {
        val prevViewer = viewModel.state.value.viewer
        val mode = viewModel.getMangaReadingMode()
        val newViewer = ReadingMode.toViewer(mode, this)
        installedViewerMode = mode

        if (window.sharedElementEnterTransition is MaterialContainerTransform) {
            // Wait until transition is complete to avoid crash on API 26
            window.sharedElementEnterTransition.doOnEnd {
                setOrientation(viewModel.getMangaOrientation())
            }
        } else {
            setOrientation(viewModel.getMangaOrientation())
        }

        // Destroy previous viewer if there was one
        if (prevViewer != null) {
            prevViewer.destroy()
            binding.viewerContainer.removeAllViews()
        }
        viewModel.onViewerLoaded(newViewer)
        updateViewerInset(readerPreferences.fullscreen.get(), readerPreferences.drawUnderCutout.get())
        binding.viewerContainer.addView(newViewer.getView())

        // SY -->
        if (newViewer is PagerViewer) {
            if (readerPreferences.pageLayout.get() == PagerConfig.PageLayout.AUTOMATIC) {
                setDoublePageMode(newViewer)
            }
            // Komiho (2026-10-14): 按**当前位置**重新对齐双页配对（旋转回来仍停在原来那一跨）。
            // 替换原来那句 `lastShiftDoubleState?.let { … }` —— 那个状态此前没有任何写入点
            // （恒为 null），于是旋转后配对退回默认排法、跨页整体挪一页。必须排在
            // setDoublePageMode 之后：它按屏幕方向设置 doublePages，并在关闭双页时清掉
            // shiftDoublePage。此处幂等；紧接着的 setChapters() 还会再对齐一次（那时页列表才就绪）。
            alignDoublePageShiftToCurrentPage(newViewer)
        }

        val manga = viewModel.state.value.manga
        val defaultReaderType = manga?.defaultReaderType(
            manga.mangaType(sourceName = sourceManager.get(manga.source)?.name),
        )
        if (
            readerPreferences.useAutoWebtoon.get() &&
            viewModel.getMangaReadingMode(resolveDefault = false) == ReadingMode.DEFAULT.flagValue &&
            defaultReaderType != null &&
            defaultReaderType == ReadingMode.WEBTOON.flagValue
        ) {
            readingModeToast?.cancel()
            if (!Injekt.get<UiPreferences>().isMonochromeEink || readerPreferences.showReadingMode.get()) {
                readingModeToast = toast(SYMR.strings.eh_auto_webtoon_snack)
            }
        } else if (readerPreferences.showReadingMode.get()) {
            // SY <--
            showReadingModeToast(viewModel.getMangaReadingMode())
        }

        // Komiho: 先摘掉上一次的加载指示器再挂新的。updateViewer() 现在可能在**首次 setChapters
        // 之前**被调用两次（喂章节前的条漫判定命中会重建 viewer，见上面 viewerChapters 的收集处），
        // 而 setChapters 只会摘掉「当前」那一个 —— 不摘旧的话，第一个指示器会永久留在
        // readerContainer 上（表现：转圈一直转、不消失）。
        loadingIndicator?.let { binding.readerContainer.removeView(it) }
        loadingIndicator = ReaderProgressIndicator(this)
        // Komiho: 创建时把当前缓存进度（若有）也带进来，避免切换 viewer 重建后错过首帧进度。
        viewModel.chapterCacheProgress.value?.let { loadingIndicator?.setProgress((it * 100).toInt()) }
        // Komiho: 重建指示器时若正处于整本缓存，补上「正在缓存」文案，避免漏帧。
        if (viewModel.chapterCaching.value) {
            loadingIndicator?.setLabel(getString(R.string.loading_caching))
        } else if (isOpeningKomgaReader) {
            loadingIndicator?.visibility = View.GONE
        }
        binding.readerContainer.addView(loadingIndicator)
        komgaOpeningPanel?.bringToFront()

        startPostponedEnterTransition()
    }

    private fun openMangaScreen() {
        viewModel.manga?.id?.let { id ->
            startActivity(
                Intent(this, KomgaMainActivity::class.java).apply {
                    action = Constants.SHORTCUT_MANGA
                    putExtra(Constants.MANGA_EXTRA, id)
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                },
            )
        }
    }

    private fun openChapterInWebView() {
        val manga = viewModel.manga ?: return
        val source = viewModel.getSource() ?: return
        assistUrl?.let {
            val intent = WebViewActivity.newIntent(this@ReaderActivity, it, source.id, manga.title)
            startActivity(intent)
        }
    }

    private fun openChapterInBrowser() {
        assistUrl?.let {
            openInBrowser(it.toUri(), forceDefaultBrowser = false)
        }
    }

    private fun shareChapter() {
        assistUrl?.let {
            val intent = it.toUri().toShareIntent(this, type = "text/plain")
            startActivity(intent)
        }
    }

    private fun showReadingModeToast(mode: Int) {
        try {
            readingModeToast?.cancel()
            readingModeToast = toast(ReadingMode.fromPreference(mode).stringRes)
        } catch (_: ArrayIndexOutOfBoundsException) {
            logcat(LogPriority.ERROR) { "Unknown reading mode: $mode" }
        }
    }

    /**
     * Called from the presenter whenever a new [viewerChapters] have been set. It delegates the
     * method to the current viewer, but also set the subtitle on the toolbar, and
     * hides or disables the reader prev/next buttons if there's a prev or next chapter
     */
    @SuppressLint("RestrictedApi")
    private fun setChapters(viewerChapters: ViewerChapters) {
        // Komiho: 摘掉后置空 —— 指示器的生命周期就到此为止，之后若再 updateViewer() 会重新挂一个。
        loadingIndicator?.let {
            it.setLabel(null)
            binding.readerContainer.removeView(it)
            loadingIndicator = null
        }
        // Komiho: 章节已就绪、但首图仍在解码 / 图像增强 → 显示纯文字提示（无进度环），
        // 避免这段黑屏无反馈；缓存进行中不显示（由进度环承担）。首图绘制完成后由 onPageLoaded 收起。
        // 实际先显示的页（requestedPage，自动翻章时为 0）若已处于 Ready/Error（预加载已解码、缓存命中，
        // 或翻到下一章复用已就绪首页），则无黑屏间隙，直接收起标志、不显示提示——否则 onPageLoaded
        // 因缓存复用不会再次触发，提示会残留在下一章图上很久才消失。
        if (isOpeningKomgaReader) {
            watchOpeningResource(viewerChapters.currChapter)
        } else if (viewModel.chapterOpening.value && !viewModel.chapterCaching.value) {
            val firstPage = viewerChapters.currChapter.pages
                ?.getOrNull(viewerChapters.currChapter.requestedPage)
            val firstPageSettled = firstPage?.statusFlow?.value is Page.State.Ready ||
                firstPage?.statusFlow?.value is Page.State.Error
            if (firstPageSettled) {
                viewModel.notifyFirstPageRendered()
            } else {
                showOpeningHint()
            }
        }
        // SY --> Komiho (2026-10-14): 旋转（viewer 重建）时页列表常常还没喂进来，真正生效的对齐
        // 落在这里 —— 与 updateViewer() 共用 [alignDoublePageShiftToCurrentPage]，只依赖当前页，
        // 因此两处都调是安全的（幂等）。这里原来有两支基于 state.indexChapterToShift /
        // indexPageToShift 与 state.lastShiftDoubleState 的「恢复 / 重算」代码，那三项全仓没有任何
        // 写入点（恒为 null，等于死代码），已随本次改动删除。
        // SY <--

        (viewModel.state.value.viewer as? PagerViewer)?.let { pagerViewer ->
            alignDoublePageShiftToCurrentPage(pagerViewer)
            // 诊断：成对是异步落到 adapter 上的，下一帧再记「屏幕上实际是哪两页」——
            // 配对错位时的实机表现就是这一对变成了相邻的另一跨。
            if (pagerViewer.config.doublePages) {
                pagerViewer.pager.post {
                    DiagLog.d(
                        KOMIHA_DOUBLE_PAGE_TAG,
                        "spread(after setChapters)=${pagerViewer.currentSpreadForLog()}",
                    )
                }
            }
        }

        viewModel.state.value.viewer?.setChapters(viewerChapters)

        lifecycleScope.launchIO {
            viewModel.getChapterUrl()?.let { url ->
                assistUrl = url
            }
        }
    }

    /**
     * Komiho: 普通打开书籍（首图解码 / 图像增强）期间的纯文字提示。无进度环，与缓存进度环区分。
     */
    private fun showOpeningHint() {
        if (openingHint != null) return
        val openedAt = komgaOpenedAt
        openingHint = object : androidx.appcompat.widget.AppCompatTextView(this) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                if (openedAt <= 0L || openingFeedbackDrawn) return
                openingFeedbackDrawn = true
                recordOpeningFrame(this, openedAt, "open-feedback", "draw")
            }
        }.apply {
            val opening = getString(R.string.loading_opening)
            val title = if (openedAt > 0L && !restoringReader) intent.getStringExtra(KomgaReaderLauncher.OPENING_TITLE) else null
            text = if (title.isNullOrBlank()) opening else "$opening\n$title"
            textSize = if (openedAt > 0L) 16f else 14f
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
            if (openedAt > 0L) {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                val inset = (24 * resources.displayMetrics.density).toInt()
                setPadding(inset, inset, inset, inset)
                updateOpeningHintColors(this, readerPreferences.readerTheme.get())
            } else {
                setTextColor(Color.LTGRAY)
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        binding.readerContainer.addView(openingHint)
    }

    private fun updateOpeningHintColors(hint: TextView, theme: Int) {
        val light = when (theme) {
            ReaderTheme.WHITE, ReaderTheme.PARCHMENT, ReaderTheme.KRAFT -> true
            ReaderTheme.AUTOMATIC -> !baseContext.isNightMode()
            else -> false
        }
        hint.setBackgroundColor(if (light) Color.WHITE else Color.BLACK)
        hint.setTextColor(if (light) Color.BLACK else Color.WHITE)
    }

    private fun recordReaderStage(openedAt: Long, stage: String, details: String = "") {
        KomgaReaderLauncher.recordOpeningStage(openedAt, if (restoringReader) "restore-$stage" else stage, details)
    }

    private fun watchOpeningResource(chapter: ReaderChapter) {
        if (openingKomgaChapter === chapter) return
        openingKomgaChapter = chapter
        val openedAt = komgaOpenedAt
        recordReaderStage(openedAt, "open-page-list-ready")
        openingResourceWatch?.cancel()
        val pages = chapter.pages.orEmpty()
        if (pages.isEmpty()) return
        val page = pages[chapter.requestedPage.coerceIn(0, pages.lastIndex)]
        openingResourceWatch = lifecycleScope.launch {
            when (page.statusFlow.first { it is Page.State.Ready || it is Page.State.Error }) {
                is Page.State.Ready -> recordReaderStage(
                    openedAt, "open-page-source-ready", " page=${page.number}",
                )
                else -> Unit
            }
        }
    }

    private fun recordOpeningFrame(view: View, openedAt: Long, stage: String, fallbackSample: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view.isHardwareAccelerated) {
            view.viewTreeObserver.registerFrameCommitCallback {
                recordReaderStage(openedAt, stage, " sample=commit")
            }
        } else {
            recordReaderStage(openedAt, stage, " sample=$fallbackSample")
        }
    }

    /** Called during pre-draw with the visible page's actual image ready to draw. */
    internal fun onPageDisplayReady(page: ReaderPage): Boolean {
        if (!isOpeningKomgaReader || page.chapter !== openingKomgaChapter) return false
        val openedAt = komgaOpenedAt
        recordReaderStage(openedAt, "open-image-ready", " page=${page.number}")
        finishKomgaOpening()
        recordOpeningFrame(binding.readerContainer, openedAt, "open", "pre-draw")
        return true
    }

    internal fun onPageDisplayFailed(page: ReaderPage) {
        if (!isOpeningKomgaReader || page.chapter !== openingKomgaChapter) return
        recordReaderStage(komgaOpenedAt, "open-page-error", " page=${page.number}")
        finishKomgaOpening()
    }

    private fun onKomgaOpeningFailed() {
        if (!isOpeningKomgaReader) return
        recordReaderStage(komgaOpenedAt, "open-chapter-error")
        finishKomgaOpening()
    }

    private fun finishKomgaOpening() {
        komgaOpenedAt = 0L
        openingResourceWatch?.cancel()
        openingResourceWatch = null
        openingKomgaChapter = null
        intent.removeExtra(KomgaReaderLauncher.OPENED_AT)
        // The listener may run inside traversal. Make the hint disappear in this frame
        // while leaving removal from the view tree to hideOpeningHint's posted cleanup.
        openingHint?.visibility = View.INVISIBLE
        hideOpeningHint()
        viewModel.notifyFirstPageRendered()
    }

    private fun hideOpeningHint() {
        val view = openingHint ?: return
        // Komiho: 状态先同步清空（后续 showOpeningHint 可立即重建），实际 removeView 统一
        // post 到下一帧 —— onPageLoaded 可能由 SSIV 在布局/绘制遍历中回调，同步 removeView
        // 会在遍历中途改 children 数组，触发 dispatchDraw NPE（竖屏开增强打开即崩，真机实锤）。
        openingHint = null
        binding.readerContainer.post {
            binding.readerContainer.removeView(view)
        }
    }

    /**
     * Called from the presenter if the initial load couldn't load the pages of the chapter. In
     * this case the activity is closed and a toast is shown to the user.
     */
    private fun showKomgaOpeningRecovery(state: ReaderViewModel.KomgaOpeningRecovery?) {
        if (state == null) {
            komgaOpeningPanel?.let { binding.readerContainer.removeView(it) }
            komgaOpeningPanel = null
            return
        }
        val panel = komgaOpeningPanel ?: ReaderNetworkPanel(this, onBackPressedDispatcher::onBackPressed).also {
            komgaOpeningPanel = it
            binding.readerContainer.addView(
                it,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
                    val inset = (12 * resources.displayMetrics.density).roundToInt()
                    setMargins(inset, inset, inset, inset)
                },
            )
        }
        onKomgaOpeningFailed()
        val text = when {
            state.busy -> getString(R.string.komga_reader_loading_page, state.page)
            state.failure is KomgaTransportException -> getString(
                if (viewModel.isKomgaNetworkConnected) R.string.komga_reader_failed_page else R.string.komga_reader_waiting_page,
                state.page,
            )
            else -> state.failure?.localizedMessage ?: getString(R.string.komga_reader_failed_page, state.page)
        }
        panel.show(text, if (state.busy) null else viewModel::retryKomgaOpening)
        panel.bringToFront()
    }

    private fun setInitialChapterError(error: Throwable) {
        logcat(LogPriority.ERROR) { "Initial chapter failed error=${error.javaClass.simpleName}" }
        finish()
        toast(error.message)
    }

    /**
     * Called from the presenter whenever it's loading the next or previous chapter. It shows or
     * dismisses a non-cancellable dialog to prevent user interaction according to the value of
     * [show]. This is only used when the next/previous buttons on the toolbar are clicked; the
     * other cases are handled with chapter transitions on the viewers and chapter preloading.
     */
    private fun setProgressDialog(show: Boolean) {
        viewModel.setLoadingDialogVisible(show)
    }

    /**
     * Moves the viewer to the given page [index]. It does nothing if the viewer is null or the
     * page is not found.
     */
    private fun moveToPageIndex(index: Int) {
        val viewer = viewModel.state.value.viewer ?: return
        val currentChapter = viewModel.state.value.currentChapter ?: return
        val page = currentChapter.pages?.getOrNull(index) ?: return
        viewer.moveToPage(page)
    }

    /**
     * Tells the presenter to load the next chapter and mark it as active. The progress dialog
     * should be automatically shown.
     */
    private fun loadNextChapter() {
        lifecycleScope.launch {
            val previous = viewModel.state.value.currentChapter
            val loaded = viewModel.loadNextChapter()
            val state = viewModel.state.value
            firstPageAfterSwitch(previous, loaded, state.currentChapter)?.let { state.viewer?.moveToPage(it) }
        }
    }

    /**
     * Tells the presenter to load the previous chapter and mark it as active. The progress dialog
     * should be automatically shown.
     */
    private fun loadPreviousChapter() {
        lifecycleScope.launch {
            val previous = viewModel.state.value.currentChapter
            val loaded = viewModel.loadPreviousChapter()
            val state = viewModel.state.value
            firstPageAfterSwitch(previous, loaded, state.currentChapter)?.let { state.viewer?.moveToPage(it) }
        }
    }

    /**
     * Called from the viewer whenever a [page] is marked as active. It updates the values of the
     * bottom menu and delegates the change to the presenter.
     */
    fun onPageSelected(page: ReaderPage, extraPage: ReaderPage? = null) {
        viewModel.onPageSelected(page, extraPage)
    }

    // MihonSY -->
    /**
     * Called from the page holders the moment a [page]'s image finishes decoding
     * (page is Ready). Forwards to the auto-webtoon check so it runs immediately
     * when a strip is ready, instead of waiting for the user to scroll to it.
     */
    fun onPageLoaded(page: ReaderPage, displayedSecond: ReaderPage? = null) {
        viewModel.onPageRendered(page, displayedSecond)
        viewModel.maybeAutoWebtoonByAspectRatio(page)
        // Komiho: 触发「正在打开」窗口的章节首图绘制完成 → 收起提示。用 openingChapterId 而非
        // currentChapter 守卫，避免条漫自动追加 / 跨章切换时 currentChapter 切换滞后导致提示残留。
        if (!isOpeningKomgaReader && viewModel.chapterOpening.value &&
            page.chapter.chapter.id != null &&
            page.chapter.chapter.id == viewModel.openingChapterId
        ) {
            viewModel.notifyFirstPageRendered()
            hideOpeningHint()
        }
    }
    // MihonSY <--

    /**
     * Called from the viewer whenever a [page] is long clicked. A bottom sheet with a list of
     * actions to perform is shown.
     */
    fun onPageLongTap(page: ReaderPage, extraPage: ReaderPage? = null) {
        // SY -->
        viewModel.openPageDialog(page, extraPage)
        // SY <--
    }

    /**
     * Called from the viewer when the given [chapter] should be preloaded. It should be called when
     * the viewer is reaching the beginning or end of a chapter or the transition page is active.
     */
    fun requestPreloadChapter(chapter: ReaderChapter) {
        lifecycleScope.launchIO { viewModel.preload(chapter) }
    }

    /**
     * Called from the viewer to toggle the visibility of the menu. It's implemented on the
     * viewer because each one implements its own touch and key events.
     */
    fun toggleMenu() {
        setMenuVisibility(!viewModel.state.value.menuVisible)
    }

    /**
     * Called from the viewer to show the menu.
     */
    fun showMenu() {
        if (!viewModel.state.value.menuVisible) {
            setMenuVisibility(true)
        }
    }

    /**
     * Called from the viewer to hide the menu.
     */
    fun hideMenu() {
        if (viewModel.state.value.menuVisible) {
            setMenuVisibility(false)
        }
    }

    /**
     * Called from the presenter when a page is ready to be shared. It shows Android's default
     * sharing tool.
     */
    fun onShareImageResult(uri: Uri, page: ReaderPage /* SY --> */, secondPage: ReaderPage? = null /* SY <-- */) {
        val manga = viewModel.manga ?: return
        val chapter = page.chapter.chapter

        // SY -->
        val text = if (secondPage != null) {
            stringResource(
                SYMR.strings.share_pages_info, manga.title, chapter.name,
                if (resources.configuration.layoutDirection ==
                    View.LAYOUT_DIRECTION_LTR
                ) {
                    "${page.number}-${page.number + 1}"
                } else {
                    "${page.number + 1}-${page.number}"
                },
            )
        } else {
            stringResource(MR.strings.share_page_info, manga.title, chapter.name, page.number)
        }
        // SY <--

        val intent = uri.toShareIntent(
            context = applicationContext,
            message = /* SY --> */ text, // SY <--
        )
        startActivity(intent)
    }

    private fun onCopyImageResult(uri: Uri) {
        val clipboardManager = applicationContext.getSystemService<ClipboardManager>() ?: return
        val clipData = ClipData.newUri(applicationContext.contentResolver, "", uri)
        clipboardManager.setPrimaryClip(clipData)
    }

    /**
     * Called from the presenter when a page is saved or fails. It shows a message or logs the
     * event depending on the [result].
     */
    private fun onSaveImageResult(result: ReaderViewModel.SaveImageResult) {
        when (result) {
            is ReaderViewModel.SaveImageResult.Success -> {
                toast(MR.strings.picture_saved)
            }

            is ReaderViewModel.SaveImageResult.Error -> {
                logcat(LogPriority.ERROR, result.error)
            }
        }
    }

    /**
     * Called from the presenter when a page is set as cover or fails. It shows a different message
     * depending on the [result].
     */
    private fun onSetAsCoverResult(result: ReaderViewModel.SetAsCoverResult) {
        toast(
            when (result) {
                Success -> MR.strings.cover_updated
                AddToLibraryFirst -> MR.strings.notification_first_add_to_library
                Error -> MR.strings.notification_cover_update_failed
            },
        )
    }

    /**
     * Forces the user preferred [orientation] on the activity.
     */
    private fun setOrientation(orientation: Int) {
        val newOrientation = ReaderOrientation.fromPreference(orientation)
        if (newOrientation.flag != requestedOrientation) {
            requestedOrientation = newOrientation.flag
        }
    }

    /**
     * Updates viewer inset depending on fullscreen reader preferences.
     */
    private var hudTop = 0
    private var hudBottom = 0

    private fun updateViewerInset(fullscreen: Boolean, drawUnderCutout: Boolean) {
        if (!::binding.isInitialized) return
        val view = binding.viewerContainer

        view.applyInsetsPadding(ViewCompat.getRootWindowInsets(view), fullscreen, drawUnderCutout)
        ViewCompat.setOnApplyWindowInsetsListener(view) { view, windowInsets ->
            view.applyInsetsPadding(windowInsets, fullscreen, drawUnderCutout)
            windowInsets
        }
    }

    private fun View.applyInsetsPadding(
        windowInsets: WindowInsetsCompat?,
        fullscreen: Boolean,
        drawUnderCutout: Boolean,
    ) {
        val insets = when {
            !fullscreen -> windowInsets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            !drawUnderCutout -> windowInsets?.getInsets(WindowInsetsCompat.Type.displayCutout())
            else -> null
        }
            ?: Insets.NONE

        setPadding(insets.left, insets.top + hudTop, insets.right, insets.bottom + hudBottom)
    }

    /**
     * Class that handles the user preferences of the reader.
     */
    private inner class ReaderConfig {

        /**
         * Komiho: 页面图层滤镜。叠加顺序：灰度 → 图像亮度/对比度 → 反色 → 纸色坡道
         * （纸色为最终视觉，保证纸档下页面与容器衬底同色）。全部走 ColorMatrix，
         * 不进解码通道、不改像素：调节即时生效，且不占额外内存。
         */
        private fun getCombinedPaint(
            grayscale: Boolean,
            invertedColors: Boolean,
            paperStyle: ReaderTheme.PaperStyle?,
            brightness: Float,
            contrast: Float,
        ): Paint {
            return Paint().apply {
                colorFilter = ColorMatrixColorFilter(
                    ColorMatrix().apply {
                        if (grayscale) {
                            setSaturation(0f)
                        }
                        // Komiho: 图像亮度 / 对比度 —— 线性变换，ColorMatrix 可以精确表达：
                        //   out = (in - 128) * contrast + 128 + brightness
                        // 注意 ColorMatrix 的 offset 单位是 0..255（不是 0..1）。
                        // 位置在灰度之后、反色/纸色之前：纸色是坡道映射，若在它之后再拉对比度，
                        // 纸色会被一起拉偏。
                        if (contrast != 1f || brightness != 0f) {
                            val offset = 128f * (1f - contrast) + brightness
                            postConcat(
                                ColorMatrix(
                                    floatArrayOf(
                                        contrast, 0f, 0f, 0f, offset,
                                        0f, contrast, 0f, 0f, offset,
                                        0f, 0f, contrast, 0f, offset,
                                        0f, 0f, 0f, 1f, 0f,
                                    ),
                                ),
                            )
                        }
                        if (invertedColors) {
                            postConcat(
                                ColorMatrix(
                                    floatArrayOf(
                                        -1f, 0f, 0f, 0f, 255f,
                                        0f, -1f, 0f, 0f, 255f,
                                        0f, 0f, -1f, 0f, 255f,
                                        0f, 0f, 0f, 1f, 0f,
                                    ),
                                ),
                            )
                        }
                        paperStyle?.let { postConcat(ReaderTheme.buildPaperMatrix(it)) }
                    },
                )
            }
        }

        /**
         * Komiho: 按阅读器背景档位设置容器衬底。纸化档位（羊皮纸/牛皮纸）贴无缝平铺
         * 纸纹，与页面纸色滤镜（[setLayerPaint]）的白场同色衔接；其余维持纯色。
         */
        private fun applyReaderBackground(theme: Int) {
            val paperDrawableRes = when (theme) {
                ReaderTheme.PARCHMENT -> R.drawable.reader_bg_parchment
                ReaderTheme.KRAFT -> R.drawable.reader_bg_kraft
                else -> null
            }
            val solid = when (theme) {
                ReaderTheme.WHITE -> Color.WHITE
                ReaderTheme.GRAY -> if (Injekt.get<UiPreferences>().isMonochromeEink) {
                    Color.GRAY
                } else {
                    ReaderTheme.GRAY_BACKGROUND
                }
                ReaderTheme.AUTOMATIC -> automaticBackgroundColor()
                else -> Color.BLACK
            }
            if (paperDrawableRes != null) {
                binding.readerContainer.background =
                    ContextCompat.getDrawable(this@ReaderActivity, paperDrawableRes)
            } else {
                binding.readerContainer.setBackgroundColor(solid)
            }
            // Komiho (2026-10-26): 系统栏透明之后，栏位下方露出的是**窗口/根布局**的底色
            // （主题默认那一层），所以 E-Ink 纯色档会出现「内容白、导航栏灰」。
            // 这里把窗口与根布局一起涂成同一个阅读底色，栏位就与内容连续了。
            window.decorView.setBackgroundColor(solid)
            binding.root.setBackgroundColor(solid)
        }

        /*
         * Initializes the reader subscriptions.
         */
        init {
            val ui = Injekt.get<UiPreferences>()
            readerPreferences.readerThemeChanges()
                .onEach { theme ->
                    applyReaderBackground(theme)
                    if (isOpeningKomgaReader) openingHint?.let { updateOpeningHintColors(it, theme) }
                    // Komiho: 页面纸纹随档位切换（纸档才叠，非纸档内部关闭）
                    PaperPageTexture.update(this@ReaderActivity, theme)
                }
                .launchIn(lifecycleScope)

            preferences.displayProfile.changes()
                .onEach { setDisplayProfile(it) }
                .launchIn(lifecycleScope)

            readerPreferences.keepScreenOn.changes()
                .onEach(::setKeepScreenOn)
                .launchIn(lifecycleScope)

            readerPreferences.customBrightness.changes()
                .onEach(::setCustomBrightness)
                .launchIn(lifecycleScope)

            // Komiho: 显示层滤镜的全部参数 —— 任一变化就重建 paint
            //（灰度 / 反色 / 纸色 / 图像亮度 / 图像对比度）。setLayerPaint 内部直接读偏好，
            // 这里只负责触发。
            combine(
                readerPreferences.grayscale.changes(),
                readerPreferences.invertedColors.changes(),
                // Komiho: 背景档位也要进滤镜流——纸化档位（羊皮纸/牛皮纸）需要叠纸色矩阵。
                readerPreferences.readerTheme.changes(),
                readerPreferences.brightnessFilter.changes(),
                readerPreferences.brightnessFilterValue.changes(),
            ) { _, _, _, _, _ -> Unit }
                .combine(readerPreferences.contrastFilter.changes()) { _, _ -> Unit }
                .combine(readerPreferences.contrastFilterValue.changes()) { _, _ -> Unit }
                .combine(ui.einkMode.changes()) { _, _ -> Unit }
                .combine(ui.einkColorDisplay.changes()) { _, _ -> Unit }
                .combine(ui.einkRenderGrayscale.changes()) { _, _ -> Unit }
                .onEach { setLayerPaint() }
                .launchIn(lifecycleScope)

            // Komiho: 伽马单独一条（Android 13 以下 applyGammaEffect 内部直接返回）。
            combine(
                readerPreferences.gammaFilter.changes(),
                readerPreferences.gammaFilterValue.changes(),
            ) { _, _ -> Unit }
                .onEach { applyGammaEffect() }
                .launchIn(lifecycleScope)

            combine(
                readerPreferences.fullscreen.changes(),
                readerPreferences.drawUnderCutout.changes(),
            ) { fullscreen, drawUnderCutout -> fullscreen to drawUnderCutout }
                .onEach { (fullscreen, drawUnderCutout) ->
                    updateViewerInset(fullscreen, drawUnderCutout)
                }
                .launchIn(lifecycleScope)

            // SY -->
            readerPreferences.pageLayout.changes()
                .drop(1)
                .onEach {
                    viewModel.setDoublePages(
                        (viewModel.state.value.viewer as? PagerViewer)
                            ?.config
                            ?.doublePages
                            ?: false,
                    )
                }
                .launchIn(lifecycleScope)

            // Komiho (2026-10-28): 这里原来还订阅了 dualPageSplitPaged，切换时按「拆分开 → 强制
            // doublePages=false / 拆分关 → 横屏强制 true」重排布局。那是拆分与双页合并还绑死时的
            // 补偿逻辑；两者解耦后（见 PagerConfig.dualPageSplitActive）它只会帮倒忙：
            // 横屏开着双页时一打开拆分，就把当次会话强切成单页（宽图随即被拆成两页），
            // 退出重进才恢复。现在拆分开关只由 PagerConfig 的 register 处理
            // （重建位图管线 + 关闭时清理已拆页），布局完全交给「双页合并」自己管。
            // SY <--
        }

        /**
         * Picks background color for [ReaderActivity] based on light/dark theme preference
         */
        private fun automaticBackgroundColor(): Int {
            return if (baseContext.isNightMode()) {
                ReaderTheme.GRAY_BACKGROUND
            } else {
                Color.WHITE
            }
        }

        /**
         * Sets the display profile to [path].
         */
        private fun setDisplayProfile(path: String) {
            val file = UniFile.fromUri(baseContext, path.toUri())
            if (file != null && file.exists()) {
                val inputStream = file.openInputStream()
                val outputStream = ByteArrayOutputStream()
                inputStream.use { input ->
                    outputStream.use { output ->
                        input.copyTo(output)
                    }
                }
                val data = outputStream.toByteArray()
                SubsamplingScaleImageView.setDisplayProfile(data)
                TachiyomiImageDecoder.displayProfile = data
            }
        }

        /**
         * Sets the keep screen on mode according to [enabled].
         */
        private fun setKeepScreenOn(enabled: Boolean) {
            if (enabled) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        /**
         * Sets the custom brightness overlay according to [enabled].
         */
        private fun setCustomBrightness(enabled: Boolean) {
            customBrightnessJob?.cancel()
            customBrightnessJob = null
            if (enabled) {
                customBrightnessJob = readerPreferences.customBrightnessValue.changes()
                    .sample(0.1.seconds)
                    .onEach(::setCustomBrightnessValue)
                    .launchIn(lifecycleScope)
            } else {
                setCustomBrightnessValue(0)
            }
        }

        /**
         * Sets the brightness of the screen. Range is [-75, 100].
         * From -75 to -1 a semi-transparent black view is overlaid with the minimum brightness.
         * From 1 to 100 it sets that value as brightness.
         * 0 sets system brightness and hides the overlay.
         */
        private fun setCustomBrightnessValue(value: Int) {
            val effectiveValue = if (value < 0 && Injekt.get<UiPreferences>().isEinkModeActive) 0 else value
            // Calculate and set reader brightness.
            val readerBrightness = when {
                effectiveValue > 0 -> {
                    effectiveValue / 100f
                }

                effectiveValue < 0 -> {
                    0.01f
                }

                else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            window.attributes = window.attributes.apply { screenBrightness = readerBrightness }

            viewModel.setBrightnessOverlayValue(effectiveValue)
        }

        /** Komiho: 伽马 shader / effect（只创建一次，之后只改 uniform；用 Any 存避免低版本加载 API 33 类）。 */
        private var gammaShader: Any? = null
        private var gammaRenderEffect: Any? = null

        /**
         * Komiho: shader 编译失败的闩锁。
         *
         * SkSL 编译结果是确定的（同一份源码同一台设备要么能编、要么不能），
         * 失败后再重试只会每拖一下滑杆就抛一次异常、刷一条日志 —— 拽住它，一次就够。
         */
        private var gammaShaderFailed = false

        /**
         * Komiho: 显示层滤镜统一入口（灰度 / 图像亮度 / 图像对比度 / 反色 / 纸色 + 伽马）。
         *
         * 全部作用于 `viewerContainer` 的合成层：参数一变只重建 paint 后重绘，
         * 不重新解码、不碰任何图片缓存 —— 所以拖动滑杆时外圈画面能实时跟着变。
         */
        private fun setLayerPaint() {
            // Animated pages, decoded tiles and previews may bypass the bitmap quantizer.
            // A final saturation matrix also keeps those surfaces neutral when quantization is off.
            val ui = Injekt.get<UiPreferences>()
            val effectiveGrayscale = (ui.isMonochromeEink || readerPreferences.grayscale.get()) && !ui.isEinkGrayscaleActive
            val invertedColors = readerPreferences.invertedColors.get()
            // Komiho: 图像亮度 / 对比度（线性，所有 Android 版本可用）。
            // 滑杆 −100…100 映射为：亮度 ±[BRIGHTNESS_MAX_OFFSET]、对比度 0.5…2.0 倍。
            val brightness = if (readerPreferences.brightnessFilter.get()) {
                readerPreferences.brightnessFilterValue.get().coerceIn(-100, 100) / 100f * BRIGHTNESS_MAX_OFFSET
            } else {
                0f
            }
            val contrast = if (readerPreferences.contrastFilter.get()) {
                // 正负方向幅度不同：加对比最多 2.0 倍，减对比最多到 0.5 倍（再低就整片发灰）。
                val raw = readerPreferences.contrastFilterValue.get().coerceIn(-100, 100) / 100f
                if (raw >= 0f) 1f + raw else 1f + raw * 0.5f
            } else {
                1f
            }
            // Komiho: 纸化档位（羊皮纸/牛皮纸）在既有滤镜之后再叠一层纸色坡道，
            // 白场漫画的纸面变为纸色；不进解码通道，仅合成层生效。
            val paperStyle = ReaderTheme.paperStyleOf(readerPreferences.effectiveReaderTheme)
            val paint = if (
                effectiveGrayscale ||
                invertedColors ||
                paperStyle != null ||
                brightness != 0f ||
                contrast != 1f
            ) {
                getCombinedPaint(effectiveGrayscale, invertedColors, paperStyle, brightness, contrast)
            } else {
                null
            }
            binding.viewerContainer.setLayerType(if (paint != null) LAYER_TYPE_HARDWARE else LAYER_TYPE_NONE, paint)
            applyGammaEffect()
        }

        fun clearGamma() {
            gammaShader = null
            gammaRenderEffect = null
        }

        /**
         * Komiho: 伽马是幂函数，Android 13 起通过 RuntimeShader 即时绘制。
         * 旧系统在解码时应用查找表，避免重复处理。
         */
        private fun applyGammaEffect() {
            if (Build.VERSION.SDK_INT < ToneCurveLut.SHADER_API) return
            // 「是否启用 / 是否中性」统一由 gammaValueOrNull 判断（低版本的解码期 LUT 也用它）。
            val gamma = readerPreferences.gammaValueOrNull()
            applyGammaShader(gamma != null, gamma ?: 1f)
        }

        @RequiresApi(ToneCurveLut.SHADER_API)
        private fun applyGammaShader(enabled: Boolean, gamma: Float) {
            val view = binding.viewerContainer
            if (!enabled) {
                if (gammaRenderEffect != null) {
                    view.setRenderEffect(null)
                    gammaRenderEffect = null
                }
                return
            }
            if (gammaShaderFailed) return
            try {
                val shader = (gammaShader as? RuntimeShader)
                    ?: RuntimeShader(GAMMA_SHADER).also { gammaShader = it }
                // 只更新 uniform，不重建 shader —— SkSL 在设备上要编译，频繁重建会卡。
                shader.setFloatUniform("gamma", gamma)
                // 注意：child shader 的 uniform 名不能用 `input`（AGSL 保留字，
                // 编译期直接报 "name 'input' is reserved"），这里用 `page`。
                val effect = RenderEffect.createRuntimeShaderEffect(shader, "page")
                view.setRenderEffect(effect)
                gammaRenderEffect = effect
            } catch (e: Throwable) {
                // 个别 ROM 的 RuntimeShader 不可用：退回无伽马，绝不因此让页面画不出来。
                DiagLog.w("ReaderFilter", "伽马 shader 不可用: ${e.message}")
                gammaShaderFailed = true
                view.setRenderEffect(null)
                gammaRenderEffect = null
            }
        }
    }
}
/**
 * Komiho: 图像亮度滑杆（−100…100）对应的最大像素偏移（255 制）。
 *
 * 取 ±40 是刻意保守的：墨水屏动态范围窄，再大就直接死黑或糊成一片。
 * 用户觉得不够时再推到底，而不是一上手就把图调坏。
 */
private const val BRIGHTNESS_MAX_OFFSET = 40f

/**
 * Komiho: 伽马 AGSL（`RuntimeShader`，Android 13+）。
 *
 * 只做幂变换，端点 0/1 固定 —— 这样它和对比度/亮度（ColorMatrix 那一段）串联时
 * 语义不会互相污染：伽马挪中间调，对比度绕 128 拉伸，亮度平移。
 */
private const val GAMMA_SHADER = """
uniform shader page;
uniform float gamma;

half4 main(float2 coord) {
    half4 color = page.eval(coord);
    float3 rgb = clamp(float3(color.rgb), 0.0, 1.0);
    rgb = pow(rgb, float3(gamma));
    return half4(half3(rgb), color.a);
}
"""

/**
 * Komiho (issue #17): 进阅读器后等多久再检查堆余量。
 *
 * 必须晚于首屏页图解码——太早检查看到的是「还没开始吃内存」的假宽裕，
 * 而首屏那几张大图恰恰是最需要余量的时刻。
 */
private const val READER_TRIM_DELAY_MS = 2_000L
