package app.mihonsy.komga.data.backup

import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import app.mihonsy.komga.data.webdav.WebDavConnection
import app.mihonsy.komga.data.webdav.WebDavCredentialCrypto
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.common.archive.WebDavRandomAccessSource
import okhttp3.OkHttpClient
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal data class SyncPlan(val restore: KomihoBackup.BackupPayload? = null, val problem: SyncProblem? = null)

internal enum class SyncProblem {
    NO_BACKUP, CONTENT_MISMATCH, ACCOUNT_CONFLICT, REMOTE_CHANGED, VERIFY_FAILED, UNSUPPORTED_FORMAT, PUSH_FAILED;

    fun detail(restored: Boolean) = if (restored) "merged/$name" else "sync/$name"

    fun message(context: Context): String = when (this) {
        NO_BACKUP -> context.stringResource(MR.strings.komiho_sync_no_backup)
        CONTENT_MISMATCH -> context.stringResource(MR.strings.komiho_sync_content_mismatch)
        ACCOUNT_CONFLICT -> context.stringResource(MR.strings.komiho_sync_account_conflict)
        REMOTE_CHANGED -> context.stringResource(MR.strings.komiho_sync_remote_changed)
        VERIFY_FAILED -> context.stringResource(MR.strings.komiho_sync_verify_failed)
        UNSUPPORTED_FORMAT -> context.stringResource(MR.strings.komiho_sync_unsupported_format)
        PUSH_FAILED -> context.getString(R.string.sync_push_unconfirmed)
    }
}

// SY --> Komiho: WebDAV 同步引擎（设置 → 备份与同步 → 同步）。
// 统一同步模型：任何一次同步（手动 + 触发条件）= 拉远端最新 → 较新胜合并进本地 → 需要时导出推送。
// 推送前必须先合并：本机旧快照不得直接覆盖远端，防止多机场景回退他机新进度。
// 凭据（连接密码/备份密码）统一 enc1: 加密落盘；decryptStored 兼容历史明文，保存时即升级。
// 结果只走 app 内反馈（本应用不申请通知权限）：自动同步成功静默（仅写 last_* 供主屏状态行），
// 失败才 toast；手动推送/恢复完成后 toast 确认。
// last_result 持久化为语言中立键（`ok[:detail]` / `fail:<原因原文>`），展示时才本地化。
object KomihoSync {

    const val KEY_URL = "komiho_sync_center_url"
    const val KEY_USER = "komiho_sync_center_user"
    const val KEY_SERVER_PASS = "komiho_sync_center_server_pass"
    const val KEY_DIR = "komiho_sync_center_dir"
    const val KEY_BACKUP_PASS = "komiho_sync_center_password"
    const val KEY_INSECURE_TLS = "komiho_sync_center_insecure_tls"
    const val KEY_TRIGGERS = "komiho_sync_triggers"
    const val KEY_CONTENT = "komiho_sync_content"
    const val KEY_ENABLED = "komiho_sync_enabled"
    const val KEY_LAST_ACTION = "komiho_sync_last_action"
    const val KEY_LAST_TIME = "komiho_sync_last_time"
    const val KEY_LAST_RESULT = "komiho_sync_last_result"

    const val ACTION_PUSH = "push"
    const val ACTION_PULL = "pull"
    const val ACTION_TEST = "test"

    const val TRIGGER_CHAPTER_READ = "chapter_read"
    const val TRIGGER_CHAPTER_OPEN = "chapter_open"
    const val TRIGGER_APP_START = "app_start"
    const val TRIGGER_FOREGROUND = "foreground"

    /**
     * 两次「自动同步」之间至少隔这么久。
     *
     * 退出阅读器时 `onPause` 与 `onCleared` 会各触发一次；反复息屏/切后台也会连着来。
     * 备份是全量快照，跳过某次不会丢数据（下次带上），所以这里宁可少刷一次网络。
     */
    private const val AUTO_SYNC_MIN_INTERVAL_MS = 20_000L

    /** 触发条件全集（键；展示文案由 UI 侧本地化）。 */
    val ALL_TRIGGERS = listOf(
        TRIGGER_CHAPTER_READ,
        TRIGGER_CHAPTER_OPEN,
        TRIGGER_APP_START,
        TRIGGER_FOREGROUND,
    )

    /** 同步内容选择（多选）：键集合。缺省 = 来源配置 + 两条阅读历史；外观/语言默认**关**。 */
    const val CONTENT_SOURCE_CONFIG = "source_config"
    const val CONTENT_WEBDAV_HISTORY = "webdav_history"
    const val CONTENT_SMB_HISTORY = "smb_history"

    /**
     * Komiho: 外观与语言（主题 / 明暗模式 / AMOLED / 应用语言 / 导航栏位置）。
     *
     * 这些键和连接数据挤在同一个 `komga_connection` SharedPreferences 里，早期实现由
     * [CONTENT_SOURCE_CONFIG] 一把打包进备份。于是每次同步（拉远端 → 导入 → 推送）都会把本地
     * 主题改回远端旧值；又因为**先导入后推送**，本地改动永远赢不了、远端永远保持旧值 ——
     * 自我固化。表现为「每次进外观页，主题/模式都回到默认」。
     *
     * 它们是设备本地口味，缺省**不开**（见 [DEFAULT_CONTENT]）。勾上才会纳入同步——
     * 那时就要接受「被远端覆盖」，这是同一个开关的两面。
     *
     * 具体键集合见 `KomgaPreferences.DISPLAY_PREF_KEYS`。
     */
    const val CONTENT_DISPLAY_PREFS = "display_prefs"

    /**
     * Komga 界面显示（首页区块；书库 / 书籍两级书架的显示模式、排序、列数；最后访问的库）。
     * 设备本地口味，缺省**不开**。键集合见 `KomgaPreferences.KOMGA_UI_PREF_KEYS`。
     *
     * 本地 / WebDAV / SMB 的浏览显示模式不在其中——它们存在 Mihon 的 `StoragePreferences`，
     * 本就不进这份备份。
     */
    const val CONTENT_KOMGA_HOME = "komga_home"

    /**
     * Komga 阅读设置（双页 / 阅读模式 / 进度气泡缩略图）。
     * 设备本地口味，缺省**不开**。键集合见 `KomgaPreferences.READER_PREF_KEYS`。
     */
    const val CONTENT_READER_SETTINGS = "reader_settings"

    /**
     * 缺省勾选：来源配置 + 两条阅读历史。
     *
     * 外观与语言 / Komga 主页 / 阅读设置 都是**设备本地显示偏好**，缺省一律不勾 ——
     * 它们以前被「来源配置」一把打包，导致每次同步把本地改回远端旧值（自我固化）。
     * 勾上就表示接受「被远端覆盖」——这是同一个开关的两面。
     */
    val DEFAULT_CONTENT = setOf(CONTENT_SOURCE_CONFIG, CONTENT_WEBDAV_HISTORY, CONTENT_SMB_HISTORY)

    internal fun content(prefs: PreferenceStore = Injekt.get()): Set<String> =
        prefs.getStringSet(KEY_CONTENT, DEFAULT_CONTENT).get().toSet()

    /**
     * 同步总开关（WebDAV 同步行行尾开关）：关闭后触发条件与手动同步全部停用，配置保留。
     * **缺省关闭** —— 未主动开启前不碰网络，也不会自动拉合远端快照。
     */
    fun syncEnabled(prefs: PreferenceStore): Boolean =
        prefs.getBoolean(KEY_ENABLED, false).get()

    private val inFlight = AtomicBoolean(false)
    private val autoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var foregroundRegistered = false

    /** Manual restore and both sync triggers mutate the same local accounts and history. */
    val busy: Boolean get() = inFlight.get()

    internal suspend fun <T : Any> tryExclusive(block: suspend () -> T): T? {
        if (!inFlight.compareAndSet(false, true)) return null
        return try {
            block()
        } finally {
            inFlight.set(false)
        }
    }

    class SyncConfig(
        val conn: WebDavConnection,
        val dir: String,
        val backupPass: String?,
        val insecureTls: Boolean = false,
    )

    /** 按开关选择客户端：默认走全局共享客户端；开启「忽略证书校验」走信任所有证书的客户端。 */
    private fun clientFor(insecure: Boolean): OkHttpClient =
        if (insecure) WebDavRandomAccessSource.insecureHttpClient() else WebDavRandomAccessSource.sharedHttpClient()

    private fun configuredUrl(prefs: PreferenceStore) =
        prefs.getString(KEY_URL, "").get().trim().trimEnd('/').takeIf { it.isNotBlank() }

    /** 读取同步中心配置；未配置返回 null。明文历史密码在此处解出。 */
    fun readConfig(prefs: PreferenceStore): SyncConfig? {
        val url = configuredUrl(prefs) ?: return null
        val serverPass = WebDavCredentialCrypto.decryptStored(prefs.getString(KEY_SERVER_PASS, "").get())
        val conn = WebDavConnection(
            id = "sync",
            name = "WebDAV 同步",
            baseUrl = url,
            user = prefs.getString(KEY_USER, "").get(),
            passEnc = WebDavCredentialCrypto.encrypt(serverPass),
        )
        val dir = prefs.getString(KEY_DIR, "komiho").get().ifBlank { "komiho" }
        val backupPass = WebDavCredentialCrypto
            .decryptStored(prefs.getString(KEY_BACKUP_PASS, "").get())
            .ifBlank { null }
        val insecureTls = prefs.getBoolean(KEY_INSECURE_TLS, false).get()
        return SyncConfig(conn, dir, backupPass, insecureTls)
    }

    fun configured(prefs: PreferenceStore): Boolean = configuredUrl(prefs) != null

    /**
     * 触发条件是否启用。
     *
     * **缺省全开**：以前缺省是空集合，用户不手动勾就永远不同步 —— 而「同步」这件事
     * 本来就该开箱即用（关掉才是例外）。老用户如果真的清空过多选，读到空集合后
     * 会把「用户显式清空」当成默认全开，属于可接受的取舍（内容选择优先级更高）。
     */
    fun triggerEnabled(prefs: PreferenceStore, trigger: String): Boolean =
        prefs.getStringSet(KEY_TRIGGERS, ALL_TRIGGERS.toSet()).get().contains(trigger)

    data class Outcome(val ok: Boolean, val message: String, val restored: Boolean = false)

    /**
     * 统一同步入口。push=true：拉→合→推（完整同步）；push=false：只拉合不推。
     * 本机合并完成时通知调用者。同步失败写 last_result，取消继续向上传播。
     */
    suspend fun sync(context: Context, push: Boolean, onRestored: () -> Unit = {}): Outcome {
        return tryExclusive { doSync(context, push, onRestored) }
            ?: Outcome(false, context.stringResource(MR.strings.komiho_sync_busy))
    }

    private suspend fun doSync(context: Context, push: Boolean, onRestored: () -> Unit): Outcome {
        val prefs = Injekt.get<PreferenceStore>()
        val action = if (push) ACTION_PUSH else ACTION_PULL
        val cfg = readConfig(prefs)
            ?: return fail(context, prefs, action, context.stringResource(MR.strings.komiho_sync_not_configured))
        val snapshots = WebDavSnapshots(cfg.conn, cfg.dir, clientFor(cfg.insecureTls))
        // A settings edit while the network is busy applies to the next sync.
        val content = content(prefs)

        // 1. 拉远端最新并合并。远端无备份（首次）跳过；
        //    网络失败必须中止——不带合并直接推送等于盲传旧快照，会回退他机进度。
        val previous = try {
            snapshots.pull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: WebDavSnapshots.Changed) {
            return fail(context, prefs, action, SyncProblem.REMOTE_CHANGED)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "WebDAV 同步拉取失败" }
            return fail(context, prefs, action, e.message ?: e.javaClass.simpleName)
        }
        val restored = try {
            val remote = previous.bytes?.let {
                KomihoBackup.decodePayload(KomihoBackup.readBackupBytes(it, cfg.backupPass))
            }
            val plan = KomihoBackup.planWithLocalAccounts(remote, push, content)
            plan.problem?.let { return fail(context, prefs, action, it) }
            plan.restore?.let { payload ->
                currentCoroutineContext().ensureActive()
                // A language change can recreate Settings during the merge. Only finish the local writes.
                withContext(NonCancellable) {
                    KomihoBackup.restorePayload(
                        context, payload, KomihoBackup.isEncrypted(requireNotNull(previous.bytes)), content, syncing = true,
                    )
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: KomihoBackup.UnsupportedFormat) {
            return fail(context, prefs, action, SyncProblem.UNSUPPORTED_FORMAT)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "WebDAV 同步合并失败" }
            return fail(context, prefs, action, context.stringResource(MR.strings.komiho_sync_merge_fail, e.message ?: ""))
        }

        // 2. 远端写入失败不会回滚已完成的本机合并。状态行和即时提示都要保留这两个结果。
        return finishSync(restored != null, push, onRestored, publish = {
            val output = ByteArrayOutputStream()
            KomihoBackup.writeBackupFile(context, cfg.backupPass, output, content)
            currentCoroutineContext().ensureActive()
            snapshots.publish(previous, output.toByteArray(), !cfg.backupPass.isNullOrBlank())
        }) { problem ->
            record(prefs, action, ok = problem == null, detail = problem?.detail(restored != null).orEmpty())
            when {
                problem == null ->
                    context.stringResource(if (push) MR.strings.komiho_sync_push_ok else MR.strings.komiho_sync_pull_ok)
                restored != null -> context.getString(R.string.sync_local_merged, problem.message(context))
                else -> context.stringResource(MR.strings.komiho_sync_fail_prefix, problem.message(context))
            }
        }
    }

    internal suspend fun finishSync(
        restored: Boolean,
        push: Boolean,
        onRestored: () -> Unit,
        publish: suspend () -> Unit,
        report: (SyncProblem?) -> String,
    ): Outcome {
        if (restored) {
            _progressSynced.tryEmit(Unit)
            onRestored()
        }
        val problem = try {
            if (push) {
                currentCoroutineContext().ensureActive()
                publish()
            }
            null
        } catch (cancelled: CancellationException) {
            if (restored) report(SyncProblem.PUSH_FAILED)
            throw cancelled
        } catch (_: WebDavSnapshots.Changed) {
            SyncProblem.REMOTE_CHANGED
        } catch (_: WebDavSnapshots.VerificationFailed) {
            SyncProblem.VERIFY_FAILED
        } catch (_: Exception) {
            // A lost response cannot establish whether the server accepted the backup.
            SyncProblem.PUSH_FAILED
        }
        return Outcome(problem == null, report(problem), restored)
    }

    private fun record(prefs: PreferenceStore, action: String, ok: Boolean, detail: String) {
        prefs.getString(KEY_LAST_ACTION, "").set(action)
        prefs.getString(KEY_LAST_RESULT, "").set(if (ok) "ok:$detail" else "fail:$detail")
        // Settings observes this timestamp. Write it after the result is available.
        prefs.getLong(KEY_LAST_TIME, 0L).set(System.currentTimeMillis())
    }

    private fun fail(context: Context, prefs: PreferenceStore, action: String, problem: SyncProblem): Outcome {
        record(prefs, action, ok = false, detail = problem.detail(restored = false))
        return Outcome(false, context.stringResource(MR.strings.komiho_sync_fail_prefix, problem.message(context)))
    }

    private fun fail(context: Context, prefs: PreferenceStore, action: String, reason: String): Outcome {
        record(prefs, action, ok = false, detail = reason)
        return Outcome(false, context.stringResource(MR.strings.komiho_sync_fail_prefix, reason))
    }

    /**
     * 成功合并远端备份后发出一次，无需等待推送或校验。
     *
     * 阅读器订阅它：若同步把**当前章节**的进度更新到更靠后，且用户这次还没翻过页，
     * 就跟着跳到新页（否则「B 机切回仍在阅读器里」会一直停在旧页，看着像没同步）。
     * `extraBufferCapacity = 1`：阅读器不在前台时丢掉一次信号也无所谓 —— onResume 还会再查一遍。
     */
    private val _progressSynced = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val progressSynced: SharedFlow<Unit> = _progressSynced

    /** 自动同步的串行锁：阅读器 onPause 与 onCleared 会各触发一次，并发跑会同时读写远端快照。 */
    private val autoSyncMutex = Mutex()

    /**
     * 上次自动同步**尝试**的时刻（无论成败）。
     *
     * 失败也记：节流若只看成功，一直失败时（令牌失效、WebDAV 不可达）每次息屏/切后台
     * 都会重试并弹一次 toast，用户会被反复打搅。
     */
    @Volatile
    private var lastAutoSyncAttemptAt = 0L

    /**
     * 自动触发（触发条件命中时调用）：总开关关闭/未启用/未配置直接忽略；成功静默，失败 toast。
     *
     * 两道保护：
     *  1. **串行**：同一时刻只跑一个自动同步（退出阅读器时 onPause + onCleared 会各来一次）；
     *  2. **节流**：距上次尝试 [AUTO_SYNC_MIN_INTERVAL_MS] 内不再重复（成败都算）。备份是全量
     *     快照，跳过不会丢数据 —— 只是晚一点带上，换来「反复息屏/切后台」时不刷网络、不刷提示。
     */
    fun autoSync(context: Context, trigger: String) {
        val prefs = Injekt.get<PreferenceStore>()
        if (!syncEnabled(prefs)) return
        if (!triggerEnabled(prefs, trigger)) return
        if (!configured(prefs)) return
        val app = context.applicationContext
        autoScope.launch {
            // 「章节阅读后」带短延迟：退出阅读器/息屏时的最后一次进度写库是异步的，等它落地再导出。
            if (trigger == TRIGGER_CHAPTER_READ) delay(2_000)
            autoSyncMutex.withLock {
                val now = System.currentTimeMillis()
                if (now - lastAutoSyncAttemptAt < AUTO_SYNC_MIN_INTERVAL_MS) return@withLock
                lastAutoSyncAttemptAt = now
                val outcome = sync(app, push = true)
                if (!outcome.ok) {
                    runCatching {
                        withUIContext { app.toast(outcome.message) }
                    }
                }
            }
        }
    }

    /**
     * 该章节 URL 的阅读进度是否会进同步备份（WebDAV / SMB / 115）。
     *
     * 阅读器里的「章节阅读后」「章节打开时」两个自动触发**必须**用它判断。
     * 以前这两处直接写死 `webdav://`/`smb://` 前缀 —— 新增 115 时漏了，
     * 表现为「A 机读完退出、B 机打开还是旧进度」（115 章节压根没触发推送）。
     */
    fun syncableSourceUrl(url: String): Boolean =
        url.startsWith("webdav:") || url.startsWith("smb://") || url.startsWith("115://")

    /** 注册「应用回到前台」触发（含息屏亮屏解锁；进程内只注册一次）。 */
    fun registerForegroundTrigger(context: Context) {
        if (foregroundRegistered) return
        foregroundRegistered = true
        val app = context.applicationContext
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_START) {
                    autoSync(app, TRIGGER_FOREGROUND)
                }
            },
        )
    }

    /**
     * 测试连接：对给定配置发 PROPFIND。返回 (是否通过, 详情)——
     * 通过时详情为耗时毫秒数，失败时为原始错误文案（异常信息未本地化，原样透出）。
     * 用表单当前值即可测（不必先保存）。
     */
    fun testConnection(cfg: SyncConfig): Pair<Boolean, String> {
        val auth = WebDavRandomAccessSource.basicAuth(
            cfg.conn.user,
            WebDavCredentialCrypto.decryptStored(cfg.conn.passEnc),
        )
        return try {
            val t0 = System.currentTimeMillis()
            WebDavRandomAccessSource.propfind(cfg.conn.baseUrl, auth, clientFor(cfg.insecureTls))
            true to (System.currentTimeMillis() - t0).toString()
        } catch (e: Exception) {
            false to (e.message ?: e.javaClass.simpleName)
        }
    }

    /** 记录一次测试结果（主屏状态行联动）。 */
    fun recordTestResult(prefs: PreferenceStore, ok: Boolean, detail: String) {
        record(prefs, ACTION_TEST, ok = ok, detail = detail)
    }

    /** 主屏状态行摘要（本地化）；未配置返回 null。 */
    fun statusSummary(context: Context, prefs: PreferenceStore, time: Long): String? {
        if (!configured(prefs)) return null
        val action = prefs.getString(KEY_LAST_ACTION, "").get()
        val raw = prefs.getString(KEY_LAST_RESULT, "").get()
        if (time == 0L || action.isBlank()) {
            return context.stringResource(MR.strings.komiho_sync_status_none)
        }
        val label = context.stringResource(
            when (action) {
                ACTION_PUSH -> MR.strings.komiho_sync_action_push
                ACTION_PULL -> MR.strings.komiho_sync_action_pull
                else -> MR.strings.komiho_sync_action_test
            },
        )
        val ok = !raw.startsWith("fail:")
        val detail = if (ok) raw.removePrefix("ok:") else raw.removePrefix("fail:")
        val resultText = when {
            ok && action == ACTION_TEST -> context.stringResource(MR.strings.komiho_sync_result_test_ok, detail)
            ok -> context.stringResource(MR.strings.komiho_sync_result_ok)
            else -> {
                val merged = SyncProblem.entries.firstOrNull { detail == it.detail(restored = true) }
                if (merged != null) {
                    context.getString(R.string.sync_local_merged, merged.message(context))
                } else {
                    val problem = SyncProblem.entries.firstOrNull { detail == it.detail(restored = false) }
                    context.stringResource(MR.strings.komiho_sync_result_fail, problem?.message(context) ?: detail)
                }
            }
        }
        val timeText = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(time))
        return context.stringResource(MR.strings.komiho_sync_status_line, label, timeText, resultText)
    }
}
// SY <--
