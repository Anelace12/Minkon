package app.mihonsy.komga.data.webdav

import android.content.Context
import android.graphics.Bitmap
// SY --> Komiho Phase7: 页缓存上提为共用实现（data.remote 包），需显式导入。
import app.mihonsy.komga.data.remote.CacheLimits
import app.mihonsy.komga.data.remote.CachingArchiveHandle
import app.mihonsy.komga.data.remote.CoverWork
import app.mihonsy.komga.data.remote.RemotePageCache
// SY <--
import eu.kanade.tachiyomi.data.coil.decodeCoverBitmap
import eu.kanade.tachiyomi.util.pickCoverFirstImage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import eu.kanade.tachiyomi.util.mobi.MobiExtractor
import eu.kanade.tachiyomi.util.pdf.PdfRenderFallback
import tachiyomi.source.local.io.Format
import kotlinx.coroutines.flow.MutableStateFlow
// SY: 散图目录封面需在后台上拉目录（PROPFIND 为 suspend）。
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import logcat.logcat
import mihon.core.common.archive.ArchiveHandle
import mihon.core.common.archive.ArchiveReader
import mihon.core.common.archive.WebDavRandomAccessSource
import mihon.core.common.archive.RemoteZipReader
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.concurrent.thread

// SY --> Komiho Phase4: WebDAV 历史/书签封面 —— 打开章节时「顺便」生成首图封面。
// 思路（用户定）：ChapterLoader 打开 WebDAV 章节时若封面缓存缺失，则用独立连接按
// Range 拉首图（尾部 64KB + 中央目录 + 首图条目，通常 < 1MB 流量），采样压缩后落
// filesDir/komiho_webdav_covers/；历史/书签行读磁盘显示。
// Komiho (2026-10-02): 新增「WebDAV显示封面」并发档位（设置→高级）——**浏览器侧**封面
// 拉取速度（全局并发槽位 + 随档位缩放的最小间隔 + 失败退避 10 分钟，见 [coverForDisplay]）。
// Komiho (2026-10-13, issue #7): 档位重定义为纯「封面拉取并发」（1-8，默认 3，不再有
// 「0 = 关」）；浏览器封面**可见性**拆到选项菜单的「显示封面」开关
// （[tachiyomi.domain.storage.service.StoragePreferences.webdavBrowseShowCover]，与本地/SMB
// 同语义，一个开关同时管归档与文件夹封面）。旧双职责档位由 [migrateCoverModeIfNeeded]
// 一次性收敛。**打开章节「顺便生成」不受开关限制**：无论开关状态，打开 WebDAV 章节都会
// 照常生成封面，历史/书签/聚合卡因此始终有封面（见 [coverCachedOnly]）。
// 生成失败（不支持压缩/加密无密码/网络）只影响本次，
// 下次自动重试。缓存键 = 连接、用户名和规范 URL 的摘要，无自动 LRU（每张
// 40-70KB，可存上千张；如需回收可清 komiho_webdav_covers 目录，不影响其他缓存）。
object WebDavCoverCache {

    /** 封面缓存目录名（filesDir 下）。public 供设置页统计/清除，避免目录名漂移。 */
    const val DIR = "komiho_webdav_covers"

    /** 设置 → 高级 →「WebDAV封面拉取并发」：1-8 = 拉封面并发上限（默认 3，防风控与速度折中）。
     *  本档位**只影响速度**：可见性由浏览器选项菜单的「显示封面」开关决定
     *  （[tachiyomi.domain.storage.service.StoragePreferences.webdavBrowseShowCover]）。
     *  历史「0 = 关」双职责语义已由 [migrateCoverModeIfNeeded] 一次性收敛移除。 */
    const val KEY_COVER_CONCURRENCY = "komiho_webdav_cover_concurrency"
    private const val MAX_CONCURRENCY = 8
    private const val DEFAULT_CONCURRENCY = 3

    /** 全局限流：相邻两次封面网络任务的最小间隔。随「并发档位」缩放——档位越高越快，
     *  既保留低档位的防风控口径，又让高档位真正提速（档位 1 ≈ 400ms，8 = 50ms 下限）。 */
    private const val BASE_INTERVAL_MS = 400L
    private const val MIN_INTERVAL_FLOOR_MS = 50L
    private fun intervalMs(concurrency: Int): Long =
        (BASE_INTERVAL_MS / concurrency.coerceAtLeast(1)).coerceAtLeast(MIN_INTERVAL_FLOOR_MS)

    /** 失败退避：同章节失败后多久内不再尝试（避免受限模式下反复打请求）。 */
    private const val FAIL_RETRY_MS = 10 * 60 * 1000L

    /** 当前封面并发档位（1-8，默认 3）。 */
    fun coverConcurrency(): Int =
        Injekt.get<PreferenceStore>().getInt(KEY_COVER_CONCURRENCY, DEFAULT_CONCURRENCY).get()
            .coerceIn(1, MAX_CONCURRENCY)
    private const val MAX_PX = 450
    private const val JPEG_QUALITY = 80

    /** 正在生成的缓存键（同窗口去重：连开同一章/快速翻卷只触发一次）。 */
    private val inFlight = mutableSetOf<String>()

    /** 失败退避表：缓存键 → 上次失败时刻（elapsedRealtime）。 */
    private val failAt = HashMap<String, Long>()

    // 全局限流原语：在飞的封面任务计数 + 最小间隔时刻。并发档位每次进入时现读，
    // 用户改档立即生效，无需重建信号量。
    private val slotLock = Object()
    private var activeSlots = 0
    private val paceLock = Object()
    private var lastStart = 0L

    /** 「当前浏览目录」代号：浏览器每进入一个目录自增一次。封面任务入队时记录该代号，
     *  执行前若已过期（用户切走了）则直接作废——实现「最新目录优先」，不让旧目录的积压
     *  把新目录的封面堵在 400ms 限流队列后面。 */
    @Volatile private var activeEpoch = 0L

    /** 浏览器进入某目录时调用：自增代号并返回，使上一目录尚未执行的封面任务全部作废。 */
    fun beginDirectory(): Long {
        activeEpoch++
        return activeEpoch
    }

    /** 当前目录代号（只读，供搜索结果等"不改目录"场景沿用当前代号）。 */
    fun currentEpoch(): Long = activeEpoch

    /** 封面落盘版本号：每次成功写入 +1。展示侧 collect 它作为重组 key，生成完即可上屏。 */
    val coverTick = MutableStateFlow(0L)

    /** 是否 WebDAV 章节（双格式 webdav://connId/URL 与 webdav:URL）。 */
    fun isWebDavChapter(chapterUrl: String): Boolean = chapterUrl.startsWith("webdav:")

    private class Cover(val conn: WebDavConnection, val file: File)

    /** 旧版 v2 文件仅按 URL 区分，无法确定归属，留给用户按原设置清理。 */
    internal fun coverName(conn: WebDavConnection, fullUrl: String): String? {
        if (conn.id.isBlank() || !WebDavPaths.contains(conn.baseUrl, fullUrl)) return null
        val url = WebDavRandomAccessSource.normalizeUrl(fullUrl)
        return "v3-" + WebDavRandomAccessSource.cacheIdentity(conn.id, conn.user.ifBlank { null }, url) + ".jpg"
    }

    private fun cover(
        context: Context,
        chapterUrl: String,
        conn: WebDavConnection?,
    ): Cover? {
        if (!isWebDavChapter(chapterUrl)) return null
        val owner = conn?.takeIf { chapterUrl.startsWith("${WebDavConnectionStore.CONN_URL_PREFIX}${it.id}/") }
            ?: WebDavConnectionStore.match(chapterUrl) ?: return null
        if (conn != null && conn != owner) return null
        val name = coverName(owner, WebDavConnectionStore.extractFullUrl(chapterUrl)) ?: return null
        return Cover(owner, File(File(context.filesDir, DIR), name))
    }

    /** 只读缓存、不触发生成。**与档位无关**：档位 0（关闭）只表示不再拉取新封面，
     *  已落盘的封面仍应显示（历史/书签/聚合卡）；未缓存则返回 null。
     *  供「一次映射全量条目」的路径使用——那些路径若触发生成会把整份历史灌进限流队列。 */
    fun coverCachedOnly(context: Context, chapterUrl: String, conn: WebDavConnection? = null): File? =
        cover(context, chapterUrl, conn)?.file?.takeIf { it.isFile && it.length() > 0 }

    /** 展示用封面（**WebDAV 浏览器列表**）：
     *  [enabled] = 「显示封面」开关当前值（false → 恒 null，不显示也不发请求）；
     *  true → 命中缓存直接返回；缓存缺失则**由列表页触发限流后台生成**（本轮先占位，
     *  生成完成后 [coverTick] 自增驱动重组上屏）。列表补拉与打开章节共用同一条限流队列，
     *  突发几十行也只是按并发档位排队 + 400ms 间隔慢慢补，不会形成请求风暴。
     *  注：历史/书签/聚合卡走 [coverCachedOnly]，**不受开关影响**。 */
    fun coverForDisplay(
        context: Context,
        chapterUrl: String,
        enabled: Boolean,
        conn: WebDavConnection? = null,
    ): File? {
        if (!enabled) return null
        val cover = cover(context, chapterUrl, conn) ?: return null
        if (cover.file.isFile && cover.file.length() > 0) return cover.file
        enqueue(context, chapterUrl, cover, startDelayMs = 0L, epoch = activeEpoch)
        return null
    }

    /**
     * 异步生成封面（对外入口统一走这里）。是否**浏览器侧**发起由调用方决定——
     * 浏览器两条路径（[coverForDisplay] 与浏览页预取）只在「显示封面」开关打开时才会进来；
     * 阅读器「打开章节顺便生成」等路径不受开关限制，历史/书签/聚合卡因此始终有封面可显示。
     *
     * @param startDelayMs 生成前延迟，仅阅读器路径需要（3s，避开与阅读线程同时整本缓存
     * 下载的竞态）；列表补拉传 0。延迟在**并发槽位外**睡，不占槽位拖慢排队。
     */
    fun generateAsync(
        context: Context,
        chapterUrl: String,
        startDelayMs: Long = 3000L,
        epoch: Long? = null,
        conn: WebDavConnection? = null,
    ) {
        val cover = cover(context, chapterUrl, conn) ?: return
        if (cover.file.isFile && cover.file.length() > 0) return
        enqueue(context, chapterUrl, cover, startDelayMs, epoch)
    }

    private fun enqueue(context: Context, chapterUrl: String, cover: Cover, startDelayMs: Long, epoch: Long?) {
        val effectiveConcurrency = coverConcurrency()
        val target = cover.file
        val key = target.name
        // 失败退避：10 分钟内失败过的章节不再发请求。
        synchronized(failAt) {
            val f = failAt[key]
            if (f != null && android.os.SystemClock.elapsedRealtime() - f < FAIL_RETRY_MS) return
        }
        synchronized(inFlight) {
            if (!inFlight.add(key)) return
        }
        // SY: 散图目录章节（URL 尾斜杠）没有归档句柄，走「拉目录首图」分支；
        // 归档章节仍走原来的「拆包取首图」。
        val isDirectory = WebDavConnectionStore.extractFullUrl(chapterUrl).endsWith('/')
        val app = context.applicationContext
        // 目录限定任务（epoch 非空）记录入队代号：执行前若已过期（用户切走）则作废。
        val myEpoch = epoch
        thread(name = "webdav-cover", isDaemon = true) {
            // 读路径延迟：不占并发槽位（浏览器补拉传 0 直进队列）。
            if (startDelayMs > 0) Thread.sleep(startDelayMs)
            // 全局限流：并发槽位（用户档位，0 档按 1 算）+ 相邻任务最小间隔。改档即时生效。
            synchronized(slotLock) {
                while (activeSlots >= effectiveConcurrency) slotLock.wait()
                activeSlots++
            }
            try {
                // 目录限定任务若已过期（用户切走）→ 作废，直接释放槽位（finally 清理），
                // 不进入 400ms 节奏，把节奏让给最新目录。
                if (myEpoch != null && myEpoch != activeEpoch) return@thread
                synchronized(paceLock) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    val wait = intervalMs(effectiveConcurrency) - (now - lastStart)
                    if (wait > 0) Thread.sleep(wait)
                    lastStart = android.os.SystemClock.elapsedRealtime()
                }
                // 列表入队后可能改过账号或删除了连接。不能把另一份凭据的结果写回旧文件。
                runCatching {
                    val conn = cover.conn
                    if (WebDavConnectionStore.match(chapterUrl) != conn) return@thread
                    target.parentFile?.mkdirs()
                    if (isDirectory) {
                        generateFromDirectory(app, conn, chapterUrl, target)
                    } else {
                        generate(app, conn, chapterUrl, target)
                    }
                }.onFailure {
                    recordFailure(key)
                    logcat(LogPriority.INFO) { "[WebDavCover] 封面生成失败：${it.javaClass.simpleName}" }
                }
            } finally {
                // 生成结束才放出去：期间列表重组再触发会被 inFlight 去重挡住，不会重复拉。
                synchronized(inFlight) { inFlight.remove(key) }
                synchronized(slotLock) {
                    activeSlots--
                    slotLock.notifyAll()
                }
            }
        }
    }

    private fun recordFailure(key: String) {
        synchronized(failAt) { failAt[key] = android.os.SystemClock.elapsedRealtime() }
    }

    private fun generate(context: Context, conn: WebDavConnection, chapterUrl: String, target: File) {
        val fullUrl = WebDavConnectionStore.extractFullUrl(chapterUrl)
        val pdf = fullUrl.endsWith(".pdf", ignoreCase = true)
        if (pdf || fullUrl.substringBefore('?').substringAfterLast('.', "").lowercase() in Format.MOBI_EXTENSIONS) {
            val bmp = readDocumentCover(context, conn, fullUrl, pdf) ?: return
            writeCover(bmp, target)
            return
        }
        // 独立连接（不复用阅读器的 ArchivePageLoader 句柄，避免生命周期竞争）；
        // 与阅读器同一 fallback 目录，服务器不支持 Range 整本缓存时通常可命中已有文件。
        val source = conn.archiveSource(context, fullUrl)
        val delegate: ArchiveHandle = try {
            RemoteZipReader(source)
        } catch (e: Exception) {
            // 与 ChapterLoader 同款回落：中央目录直读不支持 → libarchive 回调路径。
            runCatching { ArchiveReader(source) }.getOrElse { err ->
                runCatching { source.close() }
                throw err
            }
        }
        // SY --> Komiho Phase5/Phase7: 封面生成同样吃页级缓存（首图已缓存则零网络）。
        // 目录名与 ChapterLoader 一致为 remote_pages（WebDAV/SMB 共用同一份页缓存）。
        val handle: ArchiveHandle = CachingArchiveHandle(
            delegate = delegate,
            cache = RemotePageCache(
                root = File(context.cacheDir, "remote_pages"),
                maxBytes = CacheLimits.maxBytes(context),
            ),
            metaKey = { source.pageCacheKey },
        )
        // SY <--
        handle.use { h ->
            // 加密包：无密码（null）或密码错误（true）时首图读不出来，直接放弃
            //（阅读器会弹密码框，输对后下次打开自然能生成）。
            if (h.encrypted && h.wrongPassword != false) return
            // 「首页」必须与阅读器同一口径：zip 条目的存储顺序 ≠ 阅读顺序（1,10,11,2…），
            // 须按 ArchivePageLoader 同款自然排序（2.jpg < 10.jpg）取第一个图片条目。
            val firstName = runCatching {
                h.useEntries { seq ->
                    seq.filter { it.isFile && ImageUtil.isImage(it.name) }
                        .sortedWith { f1, f2 -> f1.name.compareToCaseInsensitiveNaturalOrder(f2.name) }
                        .firstOrNull()?.name
                }
            }.getOrNull() ?: return
            val raw = runCatching {
                h.getInputStream(firstName)?.use { it.readBytes() }
            }.getOrNull() ?: return
            val bmp = decodeSampled({ ByteArrayInputStream(raw) }, MAX_PX) ?: return
            writeCover(bmp, target)
        }
    }

    private fun readDocumentCover(
        context: Context,
        conn: WebDavConnection,
        fullUrl: String,
        pdf: Boolean,
    ): Bitmap? = CoverWork.decode(context.cacheDir, pdf) { work ->
        conn.archiveSource(context, fullUrl, directory = work.directory).use { source -> work.copyFrom(source) }
        if (pdf) return@decode PdfRenderFallback.renderPageBitmap(work.source.absolutePath, 0, MAX_PX)
        val book = MobiExtractor.extractImages(work.source, work.pages)
        val img = book.coverFile ?: book.imageFiles.firstOrNull() ?: return@decode null
        decodeCoverBitmap("webdav cover", MAX_PX) { img.inputStream() }
    }

    /**
     * SY: 散图目录章节的封面 —— 列目录（PROPFIND）→ 自然序取第一张图（与阅读器首页同口径）
     * → GET 该图 → 采样压缩落盘。只发 1 次列表 + 1 次图片请求。
     * 目录章节没有归档句柄，无法复用 [generate] 的拆包逻辑，故单独一条路径。
     *
     * Komiho: 目录内**无散图**（只有归档/书）时，回落「目录内第一个归档的首图」——
     * 与 LocalCoverFetcher 目录分支、SMB 目录封面同口径；直接调 [generate] 拆包，
     * zip/PDF/MOBI 全覆盖。否则「WebDAV 文件夹只有书时永远没有封面」（issue #7 病灶）。
     */
    private fun generateFromDirectory(context: Context, conn: WebDavConnection, chapterUrl: String, target: File) {
        val dirUrl = WebDavConnectionStore.extractFullUrl(chapterUrl)
            .let { if (it.endsWith('/')) it else "$it/" }
        val entries = runBlocking { WebDavPropfind.list(conn, dirUrl) }
        // 1) 散图优先：cover 优先 / 自然序第一张（pickCoverFirstImage，与阅读器首页同口径）。
        val images = entries.filter { it.isImage }
        val picked = pickCoverFirstImage(images.map { it.name })
            ?.let { name -> images.firstOrNull { it.name == name } }
        if (picked != null) {
            val raw = fetchBytes(conn, picked.url)
            val bmp = decodeSampled({ ByteArrayInputStream(raw) }, MAX_PX) ?: return
            writeCover(bmp, target)
            return
        }
        // 2) 回落：目录内第一个归档的首图。构造该归档的 chapterUrl（无尾斜杠 = 非目录），
        //    直接复用 [generate] 的拆包取首图路径（含页缓存，首图已缓存则零网络）。
        val firstArchive = entries.filter { it.isArchive }
            .sortedWith { a, b -> a.name.compareToCaseInsensitiveNaturalOrder(b.name) }
            .firstOrNull() ?: return
        val archiveChapterUrl = WebDavConnectionStore.toChapterUrl(conn.id, firstArchive.url)
        generate(context, conn, archiveChapterUrl, target)
    }

    /** 单图 GET（Basic 认证；复用阅读器同一条 OkHttpClient，防风控口径与页面读取一致）。 */
    private fun fetchBytes(conn: WebDavConnection, url: String): ByteArray {
        val builder = okhttp3.Request.Builder().url(url)
        val pass = WebDavCredentialCrypto.decryptStored(conn.passEnc)
        if (conn.user.isNotBlank()) {
            builder.header("Authorization", okhttp3.Credentials.basic(conn.user, pass))
        }
        val client = if (conn.insecureTls) {
            WebDavRandomAccessSource.insecureHttpClient()
        } else {
            WebDavRandomAccessSource.sharedHttpClient()
        }
        val bytes = client.newCall(builder.build())
            .execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("封面图片下载失败 HTTP ${resp.code}: $url")
                resp.body?.bytes() ?: ByteArray(0)
            }
        check(bytes.isNotEmpty()) { "封面图片为空：$url" }
        return bytes
    }

    /** 采样压缩落盘（临时文件 + rename，rename 失败回落 copy）。 */
    private fun writeCover(bmp: Bitmap, target: File) {
        runCatching {
            val tmp = File(target.parentFile, target.nameWithoutExtension + ".tmp")
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                tmp.writeBytes(out.toByteArray())
            }
            if (tmp.renameTo(target)) {
                tmp.delete()
            } else {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            coverTick.value = coverTick.value + 1
        }
        bmp.recycle()
    }

    /** 采样解码统一走 [decodeCoverBitmap]（AVIF/JXL 交给 ImageDecoder；失败写一条诊断日志）。 */
    private fun decodeSampled(open: () -> ByteArrayInputStream, maxPx: Int): Bitmap? =
        decodeCoverBitmap("webdav cover", maxPx, open)

    /**
     * Komiho (2026-10-13, issue #7): 一次性收敛——旧「WebDAV显示封面」档位（0=关 / 1-6=并发）
     * 拆成「显示封面」开关 + 纯并发档（1-8）后，把存量用户的旧档位翻译过来：
     * - 旧 0 → 开关关、并发设默认 [DEFAULT_CONCURRENCY]；
     * - 旧 1-6 → 开关开、并发取旧值。
     *
     * 幂等（[tachiyomi.domain.storage.service.StoragePreferences.webdavCoverModeSplit] 标记），
     * 由 App.onCreate 调用——本 fork 的 mihon 迁移框架与 versionCode 不同轨（CI 包与正式包
     * 共用 versionCode，old == new 时直接 Noop），启动收敛才覆盖所有存量用户。
     * 全程 runCatching：失败只是维持现状，绝不让启动崩掉。
     */
    fun migrateCoverModeIfNeeded() = runCatching {
        val prefs = Injekt.get<StoragePreferences>()
        if (prefs.webdavCoverModeSplit.get()) return@runCatching
        val store = Injekt.get<PreferenceStore>()
        // 读取必须带**旧默认 0**：未设置过的用户存储里没有这个键，用新默认 3 读会把
        // 「从未开启」误判成「旧档位 3」而错误打开开关。写入不受读默认影响。
        val concurrencyPref = store.getInt(KEY_COVER_CONCURRENCY, 0)
        val old = concurrencyPref.get()
        if (old <= 0) {
            prefs.webdavBrowseShowCover.set(false)
            concurrencyPref.set(DEFAULT_CONCURRENCY)
        } else {
            prefs.webdavBrowseShowCover.set(true)
            concurrencyPref.set(old.coerceIn(1, MAX_CONCURRENCY))
        }
        prefs.webdavCoverModeSplit.set(true)
    }
}
// SY <--
