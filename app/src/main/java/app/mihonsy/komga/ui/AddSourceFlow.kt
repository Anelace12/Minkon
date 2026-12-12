package app.mihonsy.komga.ui

// SY --> Komiho Phase4: 「来源管理」重做 —— 全屏流程，替代早前的「一源一菜单入口 + WebDavFlowDialog」。
// 注意：不是 Compose Dialog——Dialog 是独立窗口，系统返回键在 Dialog 层就被消费成
// dismiss（onDismissRequest），内部的 BackHandler 收不到事件，编辑页按返回会直接
// 退回主页。这里渲染为宿主组合内的全屏 overlay（顶栏/底栏由调用方在流程打开时隐藏），
// BackHandler 与主界面同组合且后注册，返回键逐层回退：表单页 → 类型选择页 → 关闭流程。
// 视觉口径：SegmentedButton 选中 = 反色底 + 无 ✓（icon = {} 覆盖默认勾）；✓ 标记只用于来源菜单下拉的当前项。
// 流程：类型选择页（本地 → Komga → WebDAV → SMB 卡片，各类型已添加来源列在卡片下方，
// 编辑/删除为右侧图标按钮）→ 点卡片进对应表单页：
//  - WebDAV 表单：来源名称 / 协议+服务器 / 端口 / 路径 / 账户 / 测试连接 / 取消·保存
//  - Komga 表单：来源名称 / 协议+服务器 / 端口 / 认证方式二选一（账号密码 | API Key，
//    切换只切显示、不清空已输入凭据）/ 测试连接 / 取消·保存
//  - 本地：无来源名称（唯一内置来源）；存储管理权限引导（去授权 / 使用 SAF）+ 漫画根目录
// 删除需确认；删除 Komga 激活连接或当前选中来源失效时由外层/重启兜底。

import android.os.Build
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
// 115 的类型图标（与 WebDAV 的 CloudQueue 区分开）。
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import eu.kanade.tachiyomi.util.system.EinkMotion
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as composeStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.KomgaApiClient
// Komiho: 115 原生来源（OpenAPI）表单。
import app.mihonsy.komga.data.cloud115.Cloud115Api
import app.mihonsy.komga.data.cloud115.Cloud115Connection
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
// SY --> Komiho Phase4: 来源拖拽排序依赖 sh.calvin.reorderable。
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
// SY <--
import app.mihonsy.komga.data.KomgaAuthType
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.displayName
import app.mihonsy.komga.data.komgaDisplayName
import app.mihonsy.komga.data.selectionId
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import app.mihonsy.komga.data.DashboardPreferences
import kotlin.math.roundToInt
import androidx.compose.runtime.mutableFloatStateOf
import app.mihonsy.komga.data.SourceVisibilityStore
import app.mihonsy.komga.data.StartupPreferences
// SY --> Komiho Phase7: SMB 表单接入。
import app.mihonsy.komga.data.smb.SmbBrowse
import app.mihonsy.komga.data.smb.SmbConnection
import app.mihonsy.komga.data.smb.SmbConnectionStore
// SY <--
import app.mihonsy.komga.data.webdav.WebDavConnection
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import app.mihonsy.komga.data.webdav.WebDavCredentialCrypto
import app.mihonsy.komga.data.webdav.WebDavPropfind
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun SourcePortField(value: String, default: String, onChange: (String) -> Unit) {
    val invalid = !validSourcePort(value)
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(composeStringResource(R.string.addsrc_port)) },
        placeholder = { Text(composeStringResource(R.string.ui_port_default, default)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        isError = invalid,
        supportingText = if (invalid) {
            { Text(composeStringResource(R.string.ui_port_error)) }
        } else null,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
    )
}

// SY --> Komiho Phase7: SMB 报错识别——smbj 的 TransportException（含 Broken pipe）对用户
// 无意义。成因几乎总是「服务器在协商/认证阶段主动断开」：方言不匹配（SMB1-only）/ guest
// 或账号无该共享权限 / 服务器强制加密。识别命中返回 true，由调用方换成可行动的本地化提示。
/**
 * 扫描局域网内开放 SMB（TCP 445）的主机——质感文件「添加 LAN SMB 服务器」的简化版：
 * 不依赖 jcifs NBT 名字服务（SMB1 时代产物，Win10+ 常失效），直接并发探测当前
 * Wi-Fi /24 网段的 445 端口（64 线程 × 300ms 超时，254 个地址秒级完成）。
 * @return 存活主机 IP 列表（按末段升序；本机排除）。
 */
internal suspend fun scanLanSmbHosts(): List<String> = withContext(Dispatchers.IO) {
    val local = java.net.NetworkInterface.getNetworkInterfaces().asSequence()
        .flatMap { it.inetAddresses.asSequence() }
        .filterIsInstance<java.net.Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
        ?.hostAddress
        ?: return@withContext emptyList()
    val prefix = local.substringBeforeLast('.')
    val pool = java.util.concurrent.Executors.newFixedThreadPool(64)
    try {
        (1..254).map { last ->
            pool.submit(java.util.concurrent.Callable {
                val ip = "$prefix.$last"
                if (ip == local) return@Callable null
                try {
                    java.net.Socket().use { s ->
                        s.connect(java.net.InetSocketAddress(ip, 445), 300)
                        ip
                    }
                } catch (e: Exception) {
                    null
                }
            })
        }.mapNotNull { it.get() }
    } finally {
        pool.shutdownNow()
    }.sortedBy { it.substringAfterLast('.').toInt() }
}

internal fun smbIsConnectionReset(e: Throwable): Boolean {
    var cause: Throwable? = e
    while (cause != null) {
        val msg = cause.message ?: ""
        if (cause is com.hierynomus.protocol.transport.TransportException ||
            msg.contains("Broken pipe", ignoreCase = true) ||
            msg.contains("Connection reset", ignoreCase = true)
        ) {
            return true
        }
        cause = cause.cause
    }
    return false
}
// SY <--

/** 来源管理流程内的页面栈（简化为单层：表单页返回即回类型选择）。 */
internal sealed interface AddSourceScreen {
    data object TypeSelect : AddSourceScreen
    /** connId = null 新增，否则编辑该连接。 */
    data class WebDav(val connId: String?) : AddSourceScreen
    // SY --> Komiho Phase7: SMB 连接表单（host/port/share/path/domain/user/pass）。
    data class Smb(val connId: String?) : AddSourceScreen
    // SY <--
    /** Komiho: 115 连接表单（名称 / 根目录 cid / 刷新令牌）。 */
    data class Cloud115(val connId: String?) : AddSourceScreen
    data class Komga(val connId: String?) : AddSourceScreen
    data object Local : AddSourceScreen
}

/** Session only. Never put passwords, tokens or connection drafts in saved instance state. */
internal class SourceDraft : ViewModel() {
    var screen by mutableStateOf<AddSourceScreen>(AddSourceScreen.TypeSelect)
        private set
    private val text = mutableMapOf<String, MutableState<String>>()
    private val flags = mutableMapOf<String, MutableState<Boolean>>()
    private var auth: MutableState<KomgaAuthType>? = null

    // Only an opaque attempt token travels with the callback. Editing and then reverting a field
    // must not make an older success valid again.
    private var pending by mutableStateOf<Any?>(null)
    val testing: Boolean get() = pending != null
    var testMessage by mutableStateOf<String?>(null)
        private set

    fun beginTest(): Any {
        testMessage = null
        return Any().also { pending = it }
    }

    fun finishTest(attempt: Any, message: String) {
        if (pending === attempt) invalidateTest(message)
    }

    fun invalidateTest(message: String? = null) {
        pending = null
        testMessage = message
    }

    private fun <T> connectionField(initial: T): MutableState<T> {
        val state = mutableStateOf(initial)
        return object : MutableState<T> by state {
            override var value: T
                get() = state.value
                set(value) {
                    if (value != state.value) {
                        invalidateTest()
                        state.value = value
                    }
                }
        }
    }

    fun field(key: String, initial: String) = text.getOrPut(key) {
        if (key == "name") mutableStateOf(initial) else connectionField(initial)
    }
    fun flag(key: String, initial: Boolean) = flags.getOrPut(key) { connectionField(initial) }
    fun authType(initial: KomgaAuthType) = auth ?: connectionField(initial).also { auth = it }

    fun open(target: AddSourceScreen) {
        if (target == screen) return
        invalidateTest()
        text.clear()
        flags.clear()
        auth = null
        screen = target
    }
}

@Composable
internal fun rememberSourceDraft(): SourceDraft {
    val owner = LocalActivity.current as ComponentActivity
    return remember(owner) { ViewModelProvider(owner)[SourceDraft::class.java] }
}

/** 来源类型小图标（来源切换按钮 / 菜单 / 类型卡片共用）。 */
internal fun sourceIcon(kind: SourceKind): ImageVector = when (kind) {
    SourceKind.Komga -> Icons.Filled.Dns
    SourceKind.WebDav -> Icons.Filled.CloudQueue
    SourceKind.Smb -> Icons.Filled.Lan
    // 不能用 CloudQueue：那是 WebDAV 的图标，顶栏/最近卡片上两者会长得一模一样。
    SourceKind.Cloud115 -> Icons.Outlined.Storage
    SourceKind.Local -> Icons.Filled.Folder
}

/**
 * 全屏「来源管理」流程。由顶栏菜单「来源管理」打开（宿主组合内的全屏 overlay，
 * 见文件头注释：为何不用 Dialog）。
 * @param manageTick 外层权限状态翻转计数（ON_RESUME 复查），用于本地页权限卡实时刷新。
 * @param onPickLocalFolder 触发外层 SAF 选目录 launcher（结果直接写 localSourceRoot 偏好）。
 * @param onManageAccess 跳系统「所有文件访问」设置页。
 * @param onDismiss 关闭整个流程（外层负责 sourceVersion++、komgaConnected 复查与来源回落）。
 */
@Composable
internal fun AddSourceFlow(
    prefs: KomgaPreferences,
    manageTick: Int,
    localDir: UniFile?,
    onPickLocalFolder: () -> Unit,
    onManageAccess: () -> Unit,
    onDismiss: () -> Unit,
    onSaved: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val draft = rememberSourceDraft()
    val screen = draft.screen
    val activity = LocalActivity.current
    androidx.compose.runtime.DisposableEffect(activity, draft) {
        onDispose {
            draft.invalidateTest()
            // A rail tab can close this overlay without invoking its own Back handler.
            if (activity?.isChangingConfigurations != true) draft.open(AddSourceScreen.TypeSelect)
        }
    }
    fun back() {
        if (screen == AddSourceScreen.TypeSelect) onDismiss() else draft.open(AddSourceScreen.TypeSelect)
    }
    // 类型选择页列表刷新计数：每次从表单页返回 / 删除后 +1。
    var listTick by remember { mutableIntStateOf(0) }
    var deleteKomga by remember { mutableStateOf<KomgaConnection?>(null) }
    var deleteWebDav by remember { mutableStateOf<WebDavConnection?>(null) }
    // SY --> Komiho Phase7: SMB 连接删除确认状态。
    var deleteSmb by remember { mutableStateOf<SmbConnection?>(null) }
    // SY <--
    // Komiho: 115 连接删除确认状态。
    var deleteCloud115 by remember { mutableStateOf<Cloud115Connection?>(null) }

    fun saved(sourceId: String) {
        listTick++
        draft.open(AddSourceScreen.TypeSelect)
        onSaved?.invoke(sourceId)
    }
    // 返回键统一接管（本组合内后注册，优先于主界面的 BackHandler）：
    // 表单页 → 类型选择页；类型选择页 → 关闭整个流程。
    BackHandler {
        back()
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        back()
                    },
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = composeStringResource(R.string.addsrc_back_cd))
                }
                Text(
                    text = when (val s = screen) {
                        AddSourceScreen.TypeSelect -> composeStringResource(R.string.addsrc_title)
                        is AddSourceScreen.WebDav -> "WebDAV"
                        is AddSourceScreen.Smb -> "SMB"
                        is AddSourceScreen.Cloud115 -> "115"
                        is AddSourceScreen.Komga -> "Komga"
                        AddSourceScreen.Local -> composeStringResource(R.string.addsrc_type_local)
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            HorizontalDivider()
            when (val s = screen) {
                AddSourceScreen.TypeSelect -> TypeSelectContent(
                    prefs = prefs,
                    listTick = listTick,
                    onSelect = draft::open,
                    onRequestDeleteKomga = { deleteKomga = it },
                    onRequestDeleteWebDav = { deleteWebDav = it },
                    // SY --> Komiho Phase7: SMB 卡片编辑/删除回调。
                    onRequestDeleteSmb = { deleteSmb = it },
                    // SY <--
                    onRequestDeleteCloud115 = { deleteCloud115 = it },
                )

                is AddSourceScreen.WebDav -> WebDavFormPage(
                    connId = s.connId,
                    onBack = ::back,
                    onSaved = ::saved,
                )

                // SY --> Komiho Phase7: SMB 表单页。
                is AddSourceScreen.Smb -> SmbFormPage(
                    connId = s.connId,
                    onBack = ::back,
                    onSaved = ::saved,
                )
                // SY <--

                is AddSourceScreen.Cloud115 -> Cloud115FormPage(
                    connId = s.connId,
                    onBack = ::back,
                    onSaved = ::saved,
                )

                is AddSourceScreen.Komga -> KomgaFormPage(
                    prefs = prefs,
                    connId = s.connId,
                    onBack = ::back,
                    onSavedInactive = ::saved,
                    // Komga 激活连接变化（新增 / 编辑激活项）→ 重启主界面重拉数据（沿用 M1 行为）。
                    onActiveChanged = {
                        draft.open(AddSourceScreen.TypeSelect)
                        if (onSaved != null) onSaved(prefs.connection().shelfId) else restartMainFlow(context)
                    },
                )

                AddSourceScreen.Local -> LocalFormPage(
                    manageTick = manageTick,
                    localDir = localDir,
                    onPickLocalFolder = onPickLocalFolder,
                    onManageAccess = onManageAccess,
                    onDone = {
                        draft.open(AddSourceScreen.TypeSelect)
                        if (onSaved != null) onSaved(SOURCE_ID_LOCAL) else onDismiss()
                    },
                )
            }
        }
    }

    // 删除确认（Komga）：删激活连接 → 删后重启主界面；非激活 → 仅刷新列表。
    deleteKomga?.let { conn ->
        val label = komgaShelfLabel(conn, prefs.connections()) ?: conn.displayName()
        AlertDialog(
            onDismissRequest = { deleteKomga = null },
            title = { Text(composeStringResource(R.string.addsrc_delete_title)) },
            text = { Text(composeStringResource(R.string.addsrc_delete_msg, label)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteKomga = null
                        if (editableKomgaSource(conn.shelfId, prefs.connections()) != conn) return@TextButton
                        val wasActive = prefs.activeConnectionId == conn.selectionId
                        prefs.deleteConnection(conn.id)
                        if (wasActive) {
                            // 剩余连接（若有）自动成为激活项；重启后用新连接重拉数据。
                            restartMainFlow(context)
                        } else {
                            listTick++
                        }
                    },
                ) { Text(composeStringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteKomga = null }) { Text(composeStringResource(R.string.cancel)) }
            },
        )
    }

    // 删除确认（WebDAV）：当前选中的该来源失效由外层 onDismiss 回落本地兜底。
    deleteWebDav?.let { conn ->
        AlertDialog(
            onDismissRequest = { deleteWebDav = null },
            title = { Text(composeStringResource(R.string.addsrc_delete_title)) },
            text = { Text(composeStringResource(R.string.addsrc_delete_msg, conn.displayName())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteWebDav = null
                        WebDavConnectionStore.remove(conn.id)
                        listTick++
                    },
                ) { Text(composeStringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteWebDav = null }) { Text(composeStringResource(R.string.cancel)) }
            },
        )
    }

    // SY --> Komiho Phase7: 删除确认（SMB）：store.remove 内部会作废该连接的 SMB 会话。
    deleteSmb?.let { conn ->
        AlertDialog(
            onDismissRequest = { deleteSmb = null },
            title = { Text(composeStringResource(R.string.addsrc_delete_title)) },
            text = { Text(composeStringResource(R.string.addsrc_delete_msg, conn.displayName())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteSmb = null
                        SmbConnectionStore.remove(conn.id)
                        listTick++
                    },
                ) { Text(composeStringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteSmb = null }) { Text(composeStringResource(R.string.cancel)) }
            },
        )
    }
    // SY <--

    // Komiho: 删除确认（115）：顺带清掉该连接的直链内存缓存。
    deleteCloud115?.let { conn ->
        AlertDialog(
            onDismissRequest = { deleteCloud115 = null },
            title = { Text(composeStringResource(R.string.addsrc_delete_title)) },
            text = { Text(composeStringResource(R.string.addsrc_delete_msg, conn.displayName())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteCloud115 = null
                        Cloud115ConnectionStore.remove(conn.id)
                        Cloud115Api.invalidateCache(conn.id)
                        listTick++
                    },
                ) { Text(composeStringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteCloud115 = null }) { Text(composeStringResource(R.string.cancel)) }
            },
        )
    }
}

// ------------------------------------------------------------ 类型选择页

@Composable
private fun TypeSelectContent(
    prefs: KomgaPreferences,
    listTick: Int,
    onSelect: (AddSourceScreen) -> Unit,
    onRequestDeleteKomga: (KomgaConnection) -> Unit,
    onRequestDeleteWebDav: (WebDavConnection) -> Unit,
    // SY --> Komiho Phase7: SMB 卡片删除回调。
    onRequestDeleteSmb: (SmbConnection) -> Unit,
    // SY <--
    onRequestDeleteCloud115: (Cloud115Connection) -> Unit,
) {
    val komgaConnected = prefs.hasConnection()
    val localName = composeStringResource(R.string.source_local)
    val komgaConns = remember(listTick, komgaConnected) { prefs.connections() }
    val webdavConns = remember(listTick) { WebDavConnectionStore.all() }
    val smbConns = remember(listTick) { SmbConnectionStore.all() }
    val cloud115Conns = remember(listTick) { Cloud115ConnectionStore.all() }

    // 可拖拽顺序（与顶栏来源菜单、聚合页卡片同源，来自 buildSourceEntries）。
    // Komga 与 WebDAV / SMB 同构：一条连接 = 一条来源。
    val ordered = remember(listTick, komgaConns) {
        mutableStateListOf<SourceEntry>().apply { addAll(buildSourceEntries(komgaConns, localName)) }
    }

    // Komiho: 冷启动落点（写入 StartupPreferences；本页只负责呈现与改写）。
    var startupBehavior by remember { mutableStateOf(StartupPreferences.behavior()) }

    val lazyListState = rememberLazyListState()
    // SY: onMove 采用库官方写法 `add(to.index, removeAt(from.index))`，**不要**再做
    // 「toIndex > fromIndex 则 -1」的修正：那样拖拽项永远插在目标项之前、无法越过它，
    // 表现为只能一格一格挪。这里用 key 反查 index（而非 from.index/to.index），
    // 天然规避了列表前方 add_header/divider/added_label 三个固定项造成的索引偏移。
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        val fromIndex = ordered.indexOfFirst { it.id == from.key.toString() }
        val toIndex = ordered.indexOfFirst { it.id == to.key.toString() }
        if (fromIndex == -1 || toIndex == -1) return@rememberReorderableLazyListState
        ordered.add(toIndex, ordered.removeAt(fromIndex))
        SourceVisibilityStore.setSourceOrder(ordered.map { it.id })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        state = lazyListState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // ---- 添加区：圆框按钮（非拖拽）----
        item(key = "add_header") {
            Text(
                composeStringResource(R.string.addsrc_add),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            val choices = listOf(
                localName to AddSourceScreen.Local,
                "Komga" to AddSourceScreen.Komga(null),
                "WebDAV" to AddSourceScreen.WebDav(null),
                "SMB" to AddSourceScreen.Smb(null),
                "115" to AddSourceScreen.Cloud115(null),
            )
            val columns = if (LocalConfiguration.current.screenWidthDp >= 600) 5 else 2
            choices.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, target) ->
                        val icon = when (target) {
                            AddSourceScreen.Local -> Icons.Filled.Folder
                            is AddSourceScreen.WebDav -> Icons.Filled.CloudQueue
                            is AddSourceScreen.Smb -> Icons.Filled.Lan
                            is AddSourceScreen.Cloud115 -> Icons.Outlined.Storage
                            else -> Icons.Filled.Dns
                        }
                        AddSourceCard(Modifier.weight(1f), icon, label) { onSelect(target) }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        item(key = "divider") { HorizontalDivider() }
        item(key = "added_label") {
            Text(
                composeStringResource(R.string.addsrc_added),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        items(ordered, key = { it.id }) { entry ->
            ReorderableItem(reorderableState, entry.id) {
                // 此内容 lambda 的 receiver 即 ReorderableCollectionItemScope，
                // dragHandle 的 receiver lambda 同作用域，draggableHandle() 可直接解析。
                SourceManageRow(
                    entry = entry,
                    komgaConns = komgaConns,
                    webdavConns = webdavConns,
                    smbConns = smbConns,
                    cloud115Conns = cloud115Conns,
                    onOpen = { connId ->
                        when (entry.kind) {
                            SourceKind.Local -> onSelect(AddSourceScreen.Local)
                            SourceKind.Komga -> onSelect(AddSourceScreen.Komga(connId))
                            SourceKind.WebDav -> onSelect(AddSourceScreen.WebDav(connId))
                            SourceKind.Smb -> onSelect(AddSourceScreen.Smb(connId))
                            SourceKind.Cloud115 -> onSelect(AddSourceScreen.Cloud115(connId))
                        }
                    },
                    onRequestDeleteKomga = onRequestDeleteKomga,
                    onRequestDeleteWebDav = onRequestDeleteWebDav,
                    onRequestDeleteSmb = onRequestDeleteSmb,
                    onRequestDeleteCloud115 = onRequestDeleteCloud115,
                    dragHandle = {
                        // 双横线拖拽手柄（落在 ReorderableCollectionItemScope）。
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .draggableHandle(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                HorizontalDivider(
                                    modifier = Modifier.width(16.dp),
                                    thickness = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                HorizontalDivider(
                                    modifier = Modifier.width(16.dp),
                                    thickness = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                )
            }
        }
        // Komiho: 冷启动落点 —— 三个行为互斥单选（语义与取值见 StartupPreferences）。
        // 按用户要求只显示标题（最近 / 最后来源 / 继续阅读），不带副标题说明。
        item(key = "startup") {
            HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 12.dp))
            Text(
                composeStringResource(R.string.startup_section),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            StartupPreferences.Behavior.entries.forEach { behavior ->
                val selected = behavior == startupBehavior
                val titleRes = when (behavior) {
                    StartupPreferences.Behavior.RECENT -> R.string.startup_recent
                    StartupPreferences.Behavior.LAST_SOURCE -> R.string.startup_last_source
                    StartupPreferences.Behavior.CONTINUE_READING -> R.string.startup_continue
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            StartupPreferences.setBehavior(behavior)
                            startupBehavior = behavior
                        }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 自绘单选圈（外圈 + 选中内点）：复用现有组件，不为一个控件引入新依赖。
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .border(
                                width = 1.5.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = composeStringResource(titleRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(
                text = composeStringResource(R.string.startup_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** 来源徽章：图标或字母（Komga 用「K」），圆角方块。 */
@Composable
private fun SourceBadge(spec: SourceBadgeSpec) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when (spec) {
            is SourceBadgeSpec.Icon -> Icon(spec.imageVector, contentDescription = null, modifier = Modifier.size(18.dp))
            is SourceBadgeSpec.Letter -> Text(spec.text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private sealed interface SourceBadgeSpec {
    data class Icon(val imageVector: ImageVector) : SourceBadgeSpec
    data class Letter(val text: String) : SourceBadgeSpec
}

/** 聚合页显示开关：开（眼睛）显示，关（斜杠眼）隐藏。 */
@Composable
private fun VisibilityToggle(name: String, visible: Boolean, onToggle: () -> Unit) {
    IconButton(onClick = onToggle, modifier = Modifier.size(48.dp)) {
        Icon(
            if (visible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff,
            contentDescription = composeStringResource(if (visible) R.string.ui_source_visible else R.string.ui_source_hidden, name),
            modifier = Modifier.size(16.dp),
            tint = if (visible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** SY: 聚合页「最近显示」滑块弹窗（来源管理眼睛点击触发）。
 *  0 = 不显示该来源卡片（闭眼），1..7 = 显示 N 条最近阅读（睁眼）。
 *  确认时写 per-source 条数 + 同步可见性（与聚合页 visibleOnDashboard 同一存储）。 */
@Composable
private fun RecentLimitSliderDialog(
    sourceName: String,
    initial: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var value by remember { mutableFloatStateOf(initial.toFloat()) }
    val selected = value.roundToInt()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(composeStringResource(R.string.settings_dashboard_recent)) },
        text = {
            Column {
                Text(
                    text = "$sourceName · " + if (selected == 0) {
                        composeStringResource(R.string.dashboard_recent_hidden)
                    } else {
                        composeStringResource(R.string.settings_dashboard_recent_summary, selected)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    valueRange = 0f..DashboardPreferences.RECENT_MAX.toFloat(),
                    steps = DashboardPreferences.RECENT_MAX - 1,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected) }) {
                Text(composeStringResource(R.string.dashboard_recent_done))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(composeStringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun AddSourceCard(modifier: Modifier, icon: ImageVector, label: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = modifier.heightIn(min = 52.dp).clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun ReorderableCollectionItemScope.SourceManageRow(
    entry: SourceEntry,
    komgaConns: List<KomgaConnection>,
    webdavConns: List<WebDavConnection>,
    smbConns: List<SmbConnection>,
    cloud115Conns: List<Cloud115Connection>,
    onOpen: (connId: String?) -> Unit,
    onRequestDeleteKomga: (KomgaConnection) -> Unit,
    onRequestDeleteWebDav: (WebDavConnection) -> Unit,
    onRequestDeleteSmb: (SmbConnection) -> Unit,
    onRequestDeleteCloud115: (Cloud115Connection) -> Unit,
    dragHandle: @Composable ReorderableCollectionItemScope.() -> Unit,
) {
    val badgeSpec = when (entry.kind) {
        SourceKind.Local -> SourceBadgeSpec.Icon(Icons.Filled.Folder)
        SourceKind.Komga -> SourceBadgeSpec.Letter("K")
        SourceKind.WebDav -> SourceBadgeSpec.Icon(Icons.Filled.CloudQueue)
        SourceKind.Smb -> SourceBadgeSpec.Icon(Icons.Filled.Lan)
        // 用文字徽章，避免和 WebDAV 的云图标在列表里分不出来。
        SourceKind.Cloud115 -> SourceBadgeSpec.Letter("115")
    }
    // Legacy Komga entries can have a URL as their shelf key and an empty stored id.
    val editable = if (entry.kind == SourceKind.Komga) editableKomgaSource(entry.id, komgaConns) else null
    val connId = when (entry.kind) {
        SourceKind.Komga -> editable?.id
        SourceKind.WebDav -> entry.id.removePrefix(SourceVisibilityStore.ID_WEBDAV_PREFIX)
        SourceKind.Smb -> entry.id.removePrefix(SourceVisibilityStore.ID_SMB_PREFIX)
        SourceKind.Cloud115 -> entry.id.removePrefix(SourceVisibilityStore.ID_CLOUD115_PREFIX)
        SourceKind.Local -> null
    }
    // 显隐开关 id：本地 = 内置 id；其余条目 id 本身就等于连接级开关 id（前缀 + connId）。
    val visId = if (entry.kind == SourceKind.Local) SourceVisibilityStore.ID_LOCAL else entry.id
    // 每个分支先落到具体类型的局部 val 再 let，确保返回类型恒为 (() -> Unit)?，
    // 不会像 if/else 那样把公共类型退化成 Any?（此前踩过的坑）。
    val deleteAction: (() -> Unit)? = when (entry.kind) {
        SourceKind.WebDav -> {
            val c = webdavConns.firstOrNull { it.id == connId }
            c?.let { { onRequestDeleteWebDav(it) } }
        }
        SourceKind.Smb -> {
            val c = smbConns.firstOrNull { it.id == connId }
            c?.let { { onRequestDeleteSmb(it) } }
        }
        SourceKind.Komga -> editable?.let { { onRequestDeleteKomga(it) } }
        SourceKind.Cloud115 -> {
            val c = cloud115Conns.firstOrNull { it.id == connId }
            c?.let { { onRequestDeleteCloud115(it) } }
        }
        SourceKind.Local -> null
    }
    val identity: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier = modifier.heightIn(min = 48.dp).clickable(
                enabled = entry.kind != SourceKind.Komga || editable != null,
                role = Role.Button,
            ) { onOpen(connId) },
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceBadge(badgeSpec)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        entry.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    // 只有本地需要「内置」说明；Komga / WebDAV / SMB 每连接已是一条独立来源，
                    // 名称本身就是身份，不再需要副标题。
                    val sub = if (entry.kind == SourceKind.Local) {
                        composeStringResource(R.string.addsrc_builtin)
                    } else {
                        null
                    }
                    if (sub != null) {
                        Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    val controls: @Composable () -> Unit = {
        // 所有来源都有显隐开关：本地用内置来源 id，Komga / WebDAV / SMB 用连接级 id
        // （即条目 id），因此这里恒有值，无需占位分支。
        // SY: 眼睛点击改为弹「聚合页最近显示」滑块弹窗（0 = 隐藏 = 闭眼，1..7 = 条数）；
        // 眼睛开合状态跟随弹窗确认结果，行 UI 其余部分不变。
        var visible by remember(visId) { mutableStateOf(SourceVisibilityStore.isVisible(visId)) }
        var showRecentSlider by remember(visId) { mutableStateOf(false) }
        VisibilityToggle(entry.name, visible) { showRecentSlider = true }
        if (showRecentSlider) {
            RecentLimitSliderDialog(
                sourceName = entry.name,
                initial = DashboardPreferences.limitFor(visId),
                onDismiss = { showRecentSlider = false },
            ) { value ->
                DashboardPreferences.setLimitFor(visId, value)
                SourceVisibilityStore.setVisible(visId, value > 0)
                visible = value > 0
                showRecentSlider = false
            }
        }
        if (connId != null) {
            IconButton(onClick = { onOpen(connId) }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Edit, contentDescription = composeStringResource(R.string.ui_source_edit, entry.name), modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
        if (deleteAction != null) {
            IconButton(onClick = { deleteAction.invoke() }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Filled.Delete, contentDescription = composeStringResource(R.string.ui_source_delete, entry.name), modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.error)
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }
        dragHandle()
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        // Four 48 dp actions and the badge used to leave 50 dp for the source name.
        if (maxWidth < 236.dp + 128.dp * LocalDensity.current.fontScale) {
            Column {
                identity(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { controls() }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                identity(Modifier.weight(1f))
                controls()
            }
        }
    }
}

// ------------------------------------------------------------ WebDAV 表单页

@Composable
private fun WebDavFormPage(
    connId: String?,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val existing = remember(connId) {
        connId?.let { id -> WebDavConnectionStore.all().firstOrNull { it.id == id } }
    }
    val parsed = remember(existing) { parseHttpUrl(existing?.baseUrl.orEmpty()) }

    val draft = rememberSourceDraft()
    var name by draft.field("name", existing?.name.orEmpty())
    var useHttps by draft.flag("useHttps", parsed.scheme == "https")
    var host by draft.field("host", parsed.host)
    var port by draft.field("port", parsed.port)
    var path by draft.field("path", parsed.path)
    var user by draft.field("user", existing?.user.orEmpty())
    var pass by draft.field("pass", "")
    var showPass by remember(LocalConfiguration.current.orientation) { mutableStateOf(false) }
    // 忽略 HTTPS 证书校验（自签名/缺中间证书的服务器）；用户显式开启，风险自付。
    var insecureTls by draft.flag("insecureTls", existing?.insecureTls ?: false)
    val testing = draft.testing

    fun buildBaseUrl(): String {
        val scheme = if (useHttps) "https" else "http"
        val portPart = if (port.isBlank()) "" else ":${port.trim()}"
        val pathPart = if (path.isBlank()) "" else if (path.startsWith("/")) path.trim() else "/${path.trim()}"
        // SY: 同 parseHttpUrl——剥 host 末尾的 DNS 根标记「.」，保证测试连接 / 保存出去的
        // baseUrl 一定不带尾点（带尾点会被 OkHttp 拒收 →「非法 WebDAV URL」）。
        return "$scheme://${host.trim().removeSuffix(".")}$portPart$pathPart"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        FieldLabel(composeStringResource(R.string.addsrc_name))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_name_hint_webdav)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_server))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.width(132.dp)) {
                SegmentedButton(
                    selected = !useHttps,
                    onClick = {
                        useHttps = false
                    },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = {},
                ) { Text("HTTP", style = MaterialTheme.typography.bodySmall) }
                SegmentedButton(
                    selected = useHttps,
                    onClick = {
                        useHttps = true
                    },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = {},
                ) { Text("HTTPS", style = MaterialTheme.typography.bodySmall) }
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                placeholder = { Text("dav.example.com") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        SourcePortField(port, if (useHttps) "443" else "80") {
            port = it
        }

        FieldLabel(composeStringResource(R.string.addsrc_path))
        OutlinedTextField(
            value = path,
            onValueChange = { path = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_path_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_account))
        OutlinedTextField(
            value = user,
            onValueChange = { user = it },
            label = { Text(composeStringResource(R.string.addsrc_username_anon)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            value = pass,
            onValueChange = { pass = it },
            label = {
                Text(
                    if (existing == null) {
                        composeStringResource(R.string.addsrc_password_new)
                    } else {
                        composeStringResource(R.string.addsrc_password_edit)
                    },
                )
            },
            singleLine = true,
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPass = !showPass }) {
                    Icon(
                        imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = composeStringResource(
                            if (showPass) R.string.addsrc_hide_password_cd else R.string.addsrc_show_password_cd,
                        ),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            composeStringResource(R.string.addsrc_keystore_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                composeStringResource(R.string.komiho_sync_field_insecure),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = insecureTls, onCheckedChange = { insecureTls = it })
        }

        Spacer(Modifier.height(16.dp))
        // 测试结果文案在组合期取好（stringResource 是 @Composable，不能在 onClick lambda 里调）。
        val okMsg = composeStringResource(R.string.addsrc_test_ok)
        val failMsg = composeStringResource(R.string.addsrc_test_failed)
        OutlinedButton(
            onClick = {
                val temp = WebDavConnection(
                    id = connId.orEmpty(),
                    name = name,
                    baseUrl = buildBaseUrl(),
                    user = user,
                    // 编辑留空 = 沿用旧密码：直接带旧密文，decryptStored 兼容明文/密文两种形态。
                    passEnc = pass.ifBlank { existing?.passEnc.orEmpty() },
                    insecureTls = insecureTls,
                )
                val attempt = draft.beginTest()
                scope.launch {
                    val result = try {
                        WebDavPropfind.list(temp, temp.baseUrl)
                        okMsg
                    } catch (e: Throwable) {
                        e.message ?: failMsg
                    }
                    draft.finishTest(attempt, result)
                }
            },
            enabled = host.isNotBlank() && validSourcePort(port) && !testing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (testing && !EinkMotion.isAnimationOff) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(composeStringResource(if (testing) R.string.ui_testing else R.string.addsrc_test))
        }
        draft.testMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it == composeStringResource(R.string.addsrc_test_ok)) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onBack) { Text(composeStringResource(R.string.cancel)) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val baseUrl = buildBaseUrl()
                    val id = if (connId == null) {
                        WebDavConnectionStore.add(name, baseUrl, user, pass, insecureTls).id
                    } else {
                        WebDavConnectionStore.update(connId, name, baseUrl, user, pass, insecureTls)
                        connId
                    }
                    onSaved(SOURCE_ID_WEBDAV_PREFIX + id)
                },
                enabled = host.isNotBlank() && validSourcePort(port),
            ) { Text(composeStringResource(R.string.action_save)) }
        }
    }
}

// SY --> Komiho Phase7: SMB 表单页（镜像 WebDavFormPage；无协议切换——SMB 恒 TCP 直连，
// 端口默认 445）。字段：名称 / 主机 / 端口 / 路径（第一段=共享名）/ 域 / 账户 / 密码。
// 测试连接：填了共享 = 列起始目录；留空 = 枚举全部共享（srvsvc RPC，质感文件同款）。
// SMB 地址模型 \\host\share\path 两层，共享是必须的——留空只是把「选共享」推迟到浏览根视图。
@Composable
private fun SmbFormPage(
    connId: String?,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val existing = remember(connId) {
        connId?.let { id -> SmbConnectionStore.all().firstOrNull { it.id == id } }
    }

    val draft = rememberSourceDraft()
    var name by draft.field("name", existing?.name.orEmpty())
    var host by draft.field("host", existing?.host.orEmpty())
    var port by draft.field("port", existing?.port?.takeUnless { it == SmbConnection.DEFAULT_PORT }?.toString().orEmpty())
    // SY: 单路径字段 = 共享名/子目录（第一段即共享名）。存储模型不变（share+path 两字段），
    // 只是表单口径与常见 SMB 地址 \\host\share\path 对齐，不拆两个输入框。
    var fullPath by draft.field(
        "fullPath",
        listOfNotNull(existing?.share?.takeIf { it.isNotBlank() }, existing?.path?.takeIf { it.isNotBlank() })
            .joinToString("/"),
    )
    var domain by draft.field("domain", existing?.domain.orEmpty())
    var user by draft.field("user", existing?.user.orEmpty())
    var pass by draft.field("pass", "")
    var showPass by remember(LocalConfiguration.current.orientation) { mutableStateOf(false) }
    val testing = draft.testing

    // 「共享名/子目录」→ (share, path)。留空 = 不指定共享（浏览根 = 列出服务器全部共享）。
    fun splitFullPath(): Pair<String, String> {
        val norm = fullPath.trim().replace('\\', '/').trim('/')
        if (norm.isEmpty()) return "" to ""
        return norm.substringBefore('/') to norm.substringAfter('/', "")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        FieldLabel(composeStringResource(R.string.addsrc_name))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_name_hint_smb)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_server))
        OutlinedTextField(
            value = host,
            onValueChange = { host = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_smb_host_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        // SY --> Komiho Phase7: 扫描局域网（质感文件「添加 LAN SMB 服务器」简化版）——
        // 并发探测当前网段 445 端口，结果点击回填主机；免手输 IP。
        var lanScanning by remember { mutableStateOf(false) }
        var lanScanned by remember { mutableStateOf(false) }
        var lanHosts by remember { mutableStateOf<List<String>>(emptyList()) }
        val scanLabel = composeStringResource(
            if (lanScanning) R.string.addsrc_smb_scanning else R.string.addsrc_smb_scan,
        )
        TextButton(
            onClick = {
                if (lanScanning) return@TextButton
                lanScanning = true
                lanScanned = false
                lanHosts = emptyList()
                scope.launch {
                    lanHosts = scanLanSmbHosts()
                    lanScanning = false
                    lanScanned = true
                }
            },
        ) {
            if (lanScanning) {
                if (EinkMotion.isAnimationOff) {
                    CircularProgressIndicator(
                        progress = { 0.25f },
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(scanLabel, style = MaterialTheme.typography.bodyMedium)
        }
        if (!lanScanning && lanScanned && lanHosts.isEmpty()) {
            Text(
                composeStringResource(R.string.addsrc_smb_scan_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        lanHosts.forEach { ip ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { host = ip }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Lan,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(ip, style = MaterialTheme.typography.bodyMedium)
            }
        }
        // SY <--

        SourcePortField(port, SmbConnection.DEFAULT_PORT.toString()) {
            port = it
        }

        // SY: 单路径字段——第一段为共享名，其余为共享内子目录。
        FieldLabel(composeStringResource(R.string.addsrc_path))
        OutlinedTextField(
            value = fullPath,
            onValueChange = { fullPath = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_smb_path_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_smb_domain))
        OutlinedTextField(
            value = domain,
            onValueChange = { domain = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_account))
        OutlinedTextField(
            value = user,
            onValueChange = { user = it },
            label = { Text(composeStringResource(R.string.addsrc_smb_user)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            value = pass,
            onValueChange = { pass = it },
            label = {
                Text(
                    if (existing == null) {
                        composeStringResource(R.string.addsrc_password_new)
                    } else {
                        composeStringResource(R.string.addsrc_password_edit)
                    },
                )
            },
            singleLine = true,
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                IconButton(onClick = { showPass = !showPass }) {
                    Icon(
                        imageVector = if (showPass) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = composeStringResource(
                            if (showPass) R.string.addsrc_hide_password_cd else R.string.addsrc_show_password_cd,
                        ),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Text(
            composeStringResource(R.string.addsrc_keystore_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(16.dp))
        // 测试结果文案在组合期取好（stringResource 是 @Composable，不能在 onClick lambda 里调）。
        val okMsg = composeStringResource(R.string.addsrc_test_ok)
        val failMsg = composeStringResource(R.string.addsrc_test_failed)
        // SY: broken pipe 提示同样在组合期取好（stringResource 是 @Composable，launch 协程里不能调）。
        val resetMsg = composeStringResource(R.string.smb_conn_reset)
        OutlinedButton(
            onClick = {
                val (share, path) = splitFullPath()
                val temp = SmbConnectionStore.temp(
                    name = name,
                    host = host,
                    port = port.trim().toIntOrNull() ?: SmbConnection.DEFAULT_PORT,
                    share = share,
                    path = path,
                    domain = domain,
                    user = user,
                    // 编辑留空 = 沿用旧密码：直接带旧密文（decryptStored 兼容明文/密文两种形态）。
                    pass = pass.ifBlank { existing?.passEnc.orEmpty() },
                )
                val attempt = draft.beginTest()
                scope.launch {
                    val result = try {
                        // SY: 未填共享 = 枚举全部共享（srvsvc RPC）；填了 = 列该共享/起始目录。
                        if (temp.share.isBlank()) {
                            SmbBrowse.listShares(temp, WebDavCredentialCrypto.decryptStored(temp.passEnc))
                        } else {
                            SmbBrowse.list(temp, WebDavCredentialCrypto.decryptStored(temp.passEnc), temp.path)
                        }
                        okMsg
                    } catch (e: Throwable) {
                        if (smbIsConnectionReset(e)) resetMsg else (e.message ?: failMsg)
                    }
                    draft.finishTest(attempt, result)
                }
            },
            enabled = host.isNotBlank() && validSourcePort(port) && !testing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (testing && !EinkMotion.isAnimationOff) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(composeStringResource(if (testing) R.string.ui_testing else R.string.addsrc_test))
        }
        draft.testMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it == composeStringResource(R.string.addsrc_test_ok)) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Spacer(Modifier.height(16.dp))
        val missingSource = composeStringResource(R.string.source_smb_missing)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onBack) { Text(composeStringResource(R.string.cancel)) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val (share, path) = splitFullPath()
                    val number = port.trim().toIntOrNull() ?: SmbConnection.DEFAULT_PORT
                    val id = if (connId == null) {
                        SmbConnectionStore.add(name, host, number, share, path, domain, user, pass).id
                    } else {
                        SmbConnectionStore.update(connId, name, host, number, share, path, domain, user, pass)
                    }
                    if (id == null) draft.invalidateTest(missingSource) else onSaved(SOURCE_ID_SMB_PREFIX + id)
                },
                enabled = host.isNotBlank() && validSourcePort(port),
            ) { Text(composeStringResource(R.string.action_save)) }
        }
    }
}

// ------------------------------------------------------------ Komga 表单页

@Composable
private fun KomgaFormPage(
    prefs: KomgaPreferences,
    connId: String?,
    onBack: () -> Unit,
    onSavedInactive: (String) -> Unit,
    onActiveChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val existing = remember(connId) { connId?.let { prefs.getConnection(it) } }
    val parsed = remember(existing) { parseHttpUrl(existing?.baseUrl.orEmpty()) }

    val draft = rememberSourceDraft()
    var name by draft.field("name", existing?.name.orEmpty())
    var useHttps by draft.flag("useHttps", parsed.scheme == "https")
    var host by draft.field("host", parsed.host)
    var port by draft.field("port", parsed.port)
    var path by draft.field("path", parsed.path)
    // 认证方式二选一：切换只切换显示哪组输入框，两组已输入的凭据均保留。
    var authType by draft.authType(existing?.authType ?: prefs.authType)
    var username by draft.field("username", existing?.username.orEmpty())
    var password by draft.field("password", existing?.password.orEmpty())
    var showPassword by remember(LocalConfiguration.current.orientation, authType) { mutableStateOf(false) }
    var showApiKey by remember(LocalConfiguration.current.orientation, authType) { mutableStateOf(false) }
    var apiKey by draft.field("apiKey", existing?.apiKey.orEmpty())
    val testing = draft.testing

    fun buildConn(): KomgaConnection {
        val scheme = if (useHttps) "https" else "http"
        val baseUrl = komgaBaseUrl(scheme, host, port, path)
        return KomgaConnection(
            id = connId ?: java.util.UUID.randomUUID().toString(),
            name = komgaDisplayName(name, baseUrl),
            baseUrl = baseUrl,
            authType = authType,
            apiKey = apiKey.trim(),
            username = username.trim(),
            password = password,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        FieldLabel(composeStringResource(R.string.addsrc_name))
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text(composeStringResource(R.string.addsrc_name_hint_komga)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FieldLabel(composeStringResource(R.string.addsrc_server))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.width(132.dp)) {
                SegmentedButton(
                    selected = !useHttps,
                    onClick = {
                        useHttps = false
                    },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = {},
                ) { Text("HTTP", style = MaterialTheme.typography.bodySmall) }
                SegmentedButton(
                    selected = useHttps,
                    onClick = {
                        useHttps = true
                    },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = {},
                ) { Text("HTTPS", style = MaterialTheme.typography.bodySmall) }
            }
            Spacer(Modifier.width(8.dp))
            OutlinedTextField(
                value = host,
                onValueChange = { host = it },
                placeholder = { Text("komga.example.com") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
        }

        SourcePortField(port, if (useHttps) "443" else "80") {
            port = it
        }

        OutlinedTextField(
            value = path,
            onValueChange = { path = it },
            label = { Text(composeStringResource(R.string.komga_base_path)) },
            placeholder = { Text("/komga") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )

        FieldLabel(composeStringResource(R.string.addsrc_auth_type))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = authType == KomgaAuthType.BASIC,
                onClick = { authType = KomgaAuthType.BASIC },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
                icon = {},
            ) { Text(composeStringResource(R.string.addsrc_auth_basic), style = MaterialTheme.typography.bodySmall) }
            SegmentedButton(
                selected = authType == KomgaAuthType.API_KEY,
                onClick = { authType = KomgaAuthType.API_KEY },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
                icon = {},
            ) { Text("API Key", style = MaterialTheme.typography.bodySmall) }
        }

        Spacer(Modifier.height(10.dp))
        if (authType == KomgaAuthType.BASIC) {
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text(composeStringResource(R.string.addsrc_username_email)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                value = password,
                onValueChange = { password = it },
                label = { Text(composeStringResource(R.string.addsrc_password)) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = composeStringResource(
                                if (showPassword) R.string.addsrc_hide_password_cd else R.string.addsrc_show_password_cd,
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("API Key") },
                singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                ),
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = composeStringResource(
                                if (showApiKey) R.string.komga_key_hide else R.string.komga_key_show,
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Spacer(Modifier.height(16.dp))
        // 测试结果文案在组合期取好（stringResource 是 @Composable，不能在 onClick lambda 里调）。
        val okMsg = composeStringResource(R.string.addsrc_test_ok)
        val failMsg = composeStringResource(R.string.addsrc_test_failed)
        OutlinedButton(
            onClick = {
                val conn = buildConn()
                val attempt = draft.beginTest()
                scope.launch {
                    val result = KomgaApiClient(conn).testConnection()
                    draft.finishTest(attempt, result.fold(
                        onSuccess = { okMsg },
                        onFailure = { it.message ?: failMsg },
                    ))
                }
            },
            enabled = host.isNotBlank() && validSourcePort(port) && !testing,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (testing && !EinkMotion.isAnimationOff) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(composeStringResource(if (testing) R.string.ui_testing else R.string.addsrc_test))
        }
        draft.testMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (it == composeStringResource(R.string.addsrc_test_ok)) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                modifier = Modifier.padding(top = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onBack) { Text(composeStringResource(R.string.cancel)) }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = {
                    val conn = buildConn()
                    val wasActive = existing?.selectionId == prefs.activeConnectionId
                    prefs.saveConnection(conn)
                    if (connId == null || wasActive) {
                        // 新增 / 编辑的是激活连接：设为激活并重启主界面用新连接重拉数据。
                        if (connId == null) prefs.activateNewKomgaSource(conn)
                        else if (conn.id.isBlank()) prefs.setActiveConnection(conn.selectionId)
                        onActiveChanged()
                    } else {
                        // 编辑非激活连接：仅落盘，返回类型选择页。
                        onSavedInactive(conn.shelfId)
                    }
                },
                enabled = host.isNotBlank() && validSourcePort(port),
            ) { Text(composeStringResource(R.string.action_save)) }
        }
    }
}

// ------------------------------------------------------------ 本地表单页

@Composable
private fun LocalFormPage(
    manageTick: Int,
    localDir: UniFile?,
    onPickLocalFolder: () -> Unit,
    onManageAccess: () -> Unit,
    onDone: () -> Unit,
) {
    // 已授予 MANAGE_EXTERNAL_STORAGE：浏览根恒为内部存储、localSourceRoot 被忽略（与主界面一致）。
    val manageGranted = remember(manageTick) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        if (manageGranted) {
            Text(composeStringResource(R.string.addsrc_perm_granted), style = MaterialTheme.typography.titleMedium)
            Text(composeStringResource(R.string.addsrc_perm_granted_desc))
        } else {
            Text(
                composeStringResource(R.string.addsrc_root),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                composeStringResource(R.string.addsrc_saf_desc),
                modifier = Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = localDir?.filePath ?: composeStringResource(R.string.addsrc_root_none),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    .padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
            Button(
                onClick = onPickLocalFolder,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
            ) { Text(composeStringResource(R.string.addsrc_pick_folder)) }
        }

        if (manageGranted || localDir != null) {
            OutlinedButton(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
            ) { Text(composeStringResource(R.string.done)) }
        }
        if (!manageGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HorizontalDivider(Modifier.padding(vertical = 20.dp))
            Text(
                composeStringResource(R.string.ui_optional_access),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onManageAccess, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(composeStringResource(R.string.addsrc_grant))
            }
        }
    }
}

// ------------------------------------------------------------ 公共小件

@Composable
private fun FieldLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
    )
}

/** Komga 激活连接变化后重启主界面（对齐 KomgaConnectActivity.restartMain 的 M1 行为）。 */
private fun restartMainFlow(context: android.content.Context) {
    context.startActivity(
        android.content.Intent(context, KomgaMainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK),
    )
    (context as? android.app.Activity)?.finish()
}
// SY <--

// ------------------------------------------------------------ 115 表单页

/**
 * Komiho: 115 连接表单。
 *
 * **两个令牌都要**（与 Simple 115 的 OpenAPI 接入完全一致，那边已把坑踩透）：
 *  - `access_token`：api.oplist.org 页面上与 refresh_token 一起给出，**可留空**，有效期约 2 小时；
 *  - `refresh_token`：**必填**，一次性 —— 每刷新一次，旧的那份立即作废。
 *
 * 核心规则：**填了 access_token 就绝不刷新**。只有 access_token 缺失或过期时才拿
 * refresh_token 去换新；否则每次保存/启动都刷一次，会撞 115 的「刷新令牌过于频繁」
 * （40140117），还白扔掉一个有效的 refresh_token。
 *
 * 保存策略：
 *  - 两个都填 → 落库后**直接用 access_token** 列一次根目录验证（不触发刷新）；
 *  - 只填 refresh_token → 落库但**不发任何请求**，首次浏览时才换 access_token；
 *  - 验证失败**不回滚删除**：万一刷新已经发生过，删掉连接会把刚换到的新令牌一起丢掉，
 *    而用户手里那份旧的已经作废，等于彻底无解。
 */
@Composable
private fun Cloud115FormPage(
    connId: String?,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val existing = remember(connId) {
        connId?.let { id -> Cloud115ConnectionStore.all().firstOrNull { it.id == id } }
    }
    val draft = rememberSourceDraft()
    var name by draft.field("name", existing?.name.orEmpty())
    var rootCid by draft.field("rootCid", existing?.rootCid ?: "0")
    // 两个都**不回显**（密码框留空 = 不修改）：既避免把运行期已换新的令牌又写回旧值，
    // 也避免在界面上暴露令牌明文。
    var accessToken by draft.field("accessToken", "")
    var token by draft.field("token", "")
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(false) }

    val openTokenPage: () -> Unit = {
        val intent = android.content.Intent(
            android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://api.oplist.org"),
        )
        runCatching { context.startActivity(intent) }
            .onFailure {
                message = "无法打开浏览器，请手动访问 https://api.oplist.org"
                messageIsError = true
            }
    }

    fun save() {
        if (busy) return
        val at = accessToken.trim()
        val rt = token.trim()
        // 「填了新的 refresh_token」= 重新授权，这时 access_token 必然也是新的 → 必须一起填。
        // 只填 refresh_token 会导致首次使用时拿它去换 access_token，而它是一次性的，
        // 换的那一下就把手里这份消耗掉了，后续一旦失败就彻底无解。
        val needBoth = existing == null || rt.isNotBlank()
        if (needBoth && (at.isBlank() || rt.isBlank())) {
            message = "请把 access_token 和 refresh_token 一起填上（两个都在 api.oplist.org 页面上）"
            messageIsError = true
            return
        }
        busy = true
        message = null
        scope.launch {
            var savedId: String? = null
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    // access_token 约 2 小时有效期，留 10 分钟余量（与 Simple 115 同口径）。
                    val expiresAt = if (at.isNotBlank()) {
                        System.currentTimeMillis() + 110 * 60_000L
                    } else {
                        0L
                    }
                    val id = if (existing == null) {
                        Cloud115ConnectionStore.add(name, rootCid, rt, at, expiresAt).id
                    } else {
                        Cloud115ConnectionStore.update(existing.id, name, rootCid, rt, at, expiresAt)
                        existing.id
                    }
                    savedId = id
                    // 取账号 id 作为跨设备标识（章节 URL 主键）。
                    // 新增、或这次换了 refresh_token（可能是另一个账号）时都要重新取。
                    val knownUserId = Cloud115ConnectionStore.get(id)?.userId.orEmpty()
                    if (knownUserId.isBlank() || rt.isNotBlank()) {
                        val user = Cloud115Api.userInfoBlocking(id)
                        Cloud115ConnectionStore.update(
                            id = id,
                            name = name,
                            rootCid = rootCid,
                            refreshToken = "",
                            userId = user.userId,
                        )
                    }
                    // 只在「手上有新鲜 access_token」时验证 —— 这样保存永远不会消耗 refresh_token。
                    val usable = Cloud115ConnectionStore.get(id)?.isAccessUsable() == true
                    if (usable) Cloud115Api.testConnection(id)
                    usable
                }
            }
            busy = false
            outcome.onSuccess { verified ->
                if (!verified) {
                    android.widget.Toast.makeText(
                        context,
                        "已保存；首次浏览时会自动换取访问令牌",
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                }
                onSaved(SOURCE_ID_CLOUD115_PREFIX + requireNotNull(savedId))
            }.onFailure { e ->
                // 连接已落库且**不删**（可能已刷新过令牌）；提示后就回列表，用户可点编辑重填。
                android.widget.Toast.makeText(
                    context,
                    "已保存，但验证失败：" + (e.message ?: "未知错误"),
                    android.widget.Toast.LENGTH_LONG,
                ).show()
                savedId?.let { onSaved(SOURCE_ID_CLOUD115_PREFIX + it) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "115 网盘（开放平台 OpenAPI）",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("来源名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = rootCid,
            onValueChange = { input -> rootCid = input.filter { it.isDigit() } },
            label = { Text("根目录 ID（0 = 根目录）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            value = accessToken,
            onValueChange = { accessToken = it },
            label = {
                Text(
                    if (existing == null) {
                        "access_token（必填，约 2 小时过期）"
                    } else {
                        "access_token（不修改则留空；换了 refresh_token 时必须一起填）"
                    },
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            value = token,
            onValueChange = { token = it },
            label = {
                Text(
                    if (existing == null) {
                        "refresh_token（必填，一次性）"
                    } else {
                        "refresh_token（留空 = 不修改）"
                    },
                )
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = openTokenPage, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Text("获取令牌（打开 api.oplist.org）")
        }
        Text(
            text = "在 api.oplist.org 选择 115 并勾选「使用 OpenList 提供的参数」，扫码后页面会同时给出 " +
                "Access Token 和 Refresh Token —— 填写授权时请把两个一起填上。填了 access_token 就不会去刷新，" +
                "也就不会提前消耗 refresh_token。之后 access_token 过期（约 2 小时），程序会自动用 " +
                "refresh_token 换新并保存，不需要你再来填。\n" +
                "注意：refresh_token 是一次性的，同一份不要同时给 OpenList 和本程序用 —— " +
                "谁先刷新，另一边的就作废了。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = if (messageIsError) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(onClick = onBack, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(composeStringResource(R.string.cancel))
            }
            Button(onClick = { save() }, enabled = !busy, modifier = Modifier.weight(1f)) {
                if (busy) {
                    if (eu.kanade.tachiyomi.util.system.EinkMotion.isAnimationOff) {
                        CircularProgressIndicator(progress = { 0.25f }, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                } else {
                    Text("保存")
                }
            }
        }
    }
}
