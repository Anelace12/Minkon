package app.mihonsy.komga.data.webdav

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import logcat.LogPriority
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.UUID

// SY --> Komiho Phase4：WebDAV 连接存储（D1.A：DataStore 单键 JSON 数组）。
//
// 连接数是个位数、无复杂查询，用 PreferenceStore 一个字符串键存 JSON 数组即可，
// 不必上 Room。密码落盘前经 [WebDavCredentialCrypto] 加密（enc1: 前缀）。
//
// 章节 URL 双格式（D2.A）：
// - 新格式：`webdav://<connId>/<完整http(s) URL>`——核对 connId 与连接根目录。
// - 只有从未包含连接 ID 的旧格式按目录匹配。恢复时用备份中的映射重写连接 ID。
// LocalSource 侧只认 `webdav:` 前缀分派，`webdav://` 天然兼容，无需改动。
object WebDavConnectionStore {

    /** 新格式章节 URL 前缀：`webdav://<connId>/<完整URL>`。 */
    const val CONN_URL_PREFIX = "webdav://"

    @Serializable
    private data class StoredConnection(
        val id: String,
        val name: String,
        val baseUrl: String,
        val user: String,
        val passEnc: String,
        // 忽略 HTTPS 证书校验（自签名/缺中间证书）；缺字段的历史 JSON 反序列化为 false。
        val insecureTls: Boolean = false,
        val awaitsLogin: Boolean = false,
        val origin: String = "",
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: PreferenceStore by lazy { Injekt.get() }

    private val storagePrefs by lazy { Injekt.get<tachiyomi.domain.storage.service.StoragePreferences>() }

    private val key = Preference.appStateKey("webdav_connections_v1")

    private val lock = Any()

    // ------------------------------------------------------------ 读取 / 写入

    private fun loadLocked(): MutableList<StoredConnection> {
        val raw = runBlocking { prefs.getString(key, "[]").get() }
        return runCatching {
            json.decodeFromString<List<StoredConnection>>(raw)
        }.getOrDefault(emptyList()).toMutableList()
    }

    private fun saveLocked(list: List<StoredConnection>) {
        val raw = json.encodeToString(list)
        runBlocking { prefs.getString(key, "[]").set(raw) }
    }

    /** A pending profile only forwards its original label until its first login. */
    internal fun backupSnapshot(createOrigin: Boolean, stored: Preference<String> = prefs.getString(key, "[]")): String = synchronized(lock) {
        val raw = stored.get()
        if (!createOrigin) return@synchronized raw
        val list = json.decodeFromString<List<StoredConnection>>(raw)
        if (list.none { !it.awaitsLogin && it.origin.isEmpty() }) return@synchronized raw
        json.encodeToString(list.map {
            if (it.awaitsLogin || it.origin.isNotEmpty()) it else it.copy(origin = UUID.randomUUID().toString())
        }).also(stored::set)
    }

    /** 全部连接（解密后的形态，仅内存使用，不要把 pass 明文写日志）。 */
    fun all(): List<WebDavConnection> = synchronized(lock) {
        migrateLegacyIfNeededLocked()
        loadLocked().map { it.toPublic() }
    }

    fun add(
        name: String,
        baseUrl: String,
        user: String,
        pass: String,
        insecureTls: Boolean = false,
    ): WebDavConnection =
        synchronized(lock) {
            val conn = StoredConnection(
                id = UUID.randomUUID().toString().replace("-", "").take(8),
                name = name.trim(),
                baseUrl = normalizeBase(baseUrl),
                user = user.trim(),
                passEnc = WebDavCredentialCrypto.encrypt(pass),
                insecureTls = insecureTls,
            )
            val list = loadLocked()
            list.add(conn)
            saveLocked(list)
            conn.toPublic()
        }

    internal fun update(
        expected: WebDavConnection,
        name: String,
        baseUrl: String,
        user: String,
        pass: String,
        insecureTls: Boolean = false,
    ): Boolean = synchronized(lock) {
        val list = loadLocked()
        val idx = list.indexOfFirst { it.id == expected.id }
        if (idx < 0 || !expected.canEditInPlace(baseUrl, user)) return@synchronized false
        val old = list[idx]
        if (old.toPublic() != expected) return@synchronized false
        val stillPending = old.awaitsLogin && old.user.isEmpty() && old.passEnc.isEmpty() &&
            user.isBlank() && pass.isBlank()
        list[idx] = old.copy(
            name = name.trim(),
            baseUrl = normalizeBase(baseUrl),
            user = user.trim(),
            // 密码留空 = 不修改旧密码（编辑框避免每次回显解密密码）
            passEnc = if (pass.isBlank()) old.passEnc else WebDavCredentialCrypto.encrypt(pass),
            awaitsLogin = stillPending,
            origin = if (old.awaitsLogin && !stillPending) "" else old.origin,
            insecureTls = insecureTls,
        )
        saveLocked(list)
        true
    }

    fun remove(id: String): Unit = synchronized(lock) {
        val list = loadLocked()
        list.removeAll { it.id == id }
        saveLocked(list)
    }

    // ------------------------------------------------------------ 章节 URL 双格式

    /** 新格式章节 URL：`webdav://<connId>/<完整http(s) URL>`。 */
    fun toChapterUrl(connId: String, fullHttpUrl: String): String = "$CONN_URL_PREFIX$connId/$fullHttpUrl"

    /** 从章节 URL 取出完整 http(s) URL（新旧格式均可）。 */
    fun extractFullUrl(chapterUrl: String): String {
        if (chapterUrl.startsWith(CONN_URL_PREFIX)) {
            // webdav://<connId>/<完整URL>：去掉前缀与 connId 段
            val rest = chapterUrl.removePrefix(CONN_URL_PREFIX)
            return rest.substringAfter('/', rest)
        }
        return chapterUrl.removePrefix("webdav:")
    }

    /**
     * 按章节 URL 匹配凭据，目录不匹配或有多个候选账号时返回 null。
     * @return (user, 明文密码) —— 密码仅内存传递，禁止落日志
     */
    fun credentialsFor(chapterUrl: String): Pair<String, String>? = synchronized(lock) {
        resolveConnLocked(chapterUrl)?.let {
            it.user to WebDavCredentialCrypto.decryptStored(it.passEnc)
        }
    }

    /** 按章节 URL 匹配连接的「忽略 HTTPS 证书校验」开关；无匹配连接 = false。 */
    fun insecureTlsFor(chapterUrl: String): Boolean = synchronized(lock) {
        resolveConnLocked(chapterUrl)?.insecureTls ?: false
    }

    /** 按章节 URL 取连接的公开信息（不含密码）：UI 路由（「打开文件位置」/启动续读/聚合页分桶）用。 */
    fun match(chapterUrl: String): WebDavConnection? = synchronized(lock) {
        if (!chapterUrl.startsWith("webdav:")) return null
        resolveConnLocked(chapterUrl)?.toPublic()
    }

    /**
     * 与 [match] 同规则，但用调用方一次性取好的连接快照 —— 列表逐行渲染时避免每行都去
     * 读偏好 + 解析 JSON。
     */
    fun matchIn(conns: List<WebDavConnection>, chapterUrl: String): WebDavConnection? =
        pickConn(conns, { it.id }, { it.baseUrl }, chapterUrl)

    /** A legacy series key is just a directory URL, shared by multiple accounts.
     * Resolve its chapter group against one snapshot, without decrypting passwords. */
    internal fun readerScope(selected: String): (String) -> Boolean {
        val roots = synchronized(lock) {
            migrateLegacyIfNeededLocked()
            loadLocked().map { ReaderRoot(it.id, it.baseUrl) }
        }
        return readerScope(selected, roots)
    }

    internal data class ReaderRoot(val id: String, val baseUrl: String)

    internal fun readerScope(selected: String, roots: List<ReaderRoot>): (String) -> Boolean {
        val onlySelected: (String) -> Boolean = { it == selected }
        fun owner(url: String) = pickConn(roots, ReaderRoot::id, ReaderRoot::baseUrl, url)
        val root = owner(selected) ?: return onlySelected
        val fullUrl = extractFullUrl(selected)
        val prefix = selected.removeSuffix(fullUrl)
        val directory = fullUrl.endsWith('/')
        // A root containing loose pages is a standalone volume. Do not include
        // subdirectories, archives or siblings inserted by older clients.
        val parent = if (directory) {
            WebDavPaths.imageSeries(root.baseUrl, fullUrl).siblingsUrl ?: return onlySelected
        } else {
            fullUrl.substringBeforeLast('/')
        }
        val parentUrl = WebDavPaths.parse(parent.trimEnd('/') + "/") ?: return onlySelected
        return { other ->
            val url = extractFullUrl(other)
            other == selected || (
                other.removeSuffix(url) == prefix && url.endsWith('/') == directory &&
                    WebDavPaths.child(parentUrl, url) != null && owner(other) == root
                )
        }
    }

    private fun resolveConnLocked(chapterUrl: String): StoredConnection? {
        migrateLegacyIfNeededLocked()
        return pickConn(loadLocked(), { it.id }, { it.baseUrl }, chapterUrl)
    }

    /** An explicit owner must still exist. Removing one of two accounts must
     * never silently give its history to the remaining account at the same URL. */
    internal fun <T> pickConn(
        conns: List<T>,
        id: (T) -> String,
        baseUrl: (T) -> String,
        chapterUrl: String,
    ): T? {
        val explicit = chapterUrl.startsWith(CONN_URL_PREFIX)
        val named = if (explicit) chapterUrl.removePrefix(CONN_URL_PREFIX).substringBefore('/') else null
        if (named != null && named.isBlank()) return null
        return matchingConnections(conns, id, baseUrl, chapterUrl).singleOrNull()
            ?.takeIf { named == null || id(it) == named }
    }

    /** Includes possible aliases of missing IDs for conservative backup filtering.
     * Never use this list to choose credentials or to open a chapter. */
    internal fun <T> matchingConnections(
        conns: List<T>,
        id: (T) -> String,
        baseUrl: (T) -> String,
        chapterUrl: String,
    ): List<T> {
        if (conns.isEmpty() || !chapterUrl.startsWith("webdav:")) return emptyList()
        val fullUrl = WebDavPaths.parse(extractFullUrl(chapterUrl)) ?: return emptyList()
        fun depth(item: T) = WebDavPaths.parse(baseUrl(item))?.let { WebDavPaths.depth(it, fullUrl) }
        if (chapterUrl.startsWith(CONN_URL_PREFIX)) {
            val connId = chapterUrl.removePrefix(CONN_URL_PREFIX).substringBefore('/')
            val exact = conns.filter { id(it) == connId }
            if (exact.isNotEmpty()) return exact.filter { depth(it) != null }
        }
        val matches = conns.mapNotNull { item -> depth(item)?.let { item to it } }
        val deepest = matches.maxOfOrNull { it.second } ?: return emptyList()
        return matches.filter { it.second == deepest }.map { it.first }
    }

    /** 把手输的文件路径解析成完整 URL：绝对 http(s) 原样；`/` 开头或裸路径拼到 base 后。 */
    fun resolveFileUrl(conn: WebDavConnection, raw: String): String {
        val input = raw.trim()
        if (input.startsWith("http://") || input.startsWith("https://")) return input
        val base = conn.baseUrl.trimEnd('/')
        return if (input.startsWith("/")) base + input else "$base/$input"
    }

    // ------------------------------------------------------------ 迁移

    // An explicitly stored [] means the last connection was deleted. Newer versions
    // also save the last opened file in webdavTestUrl, even for anonymous connections.
    internal fun legacyBaseUrl(connections: Preference<String>, lastFile: () -> String): String? {
        if (connections.isSet()) return null
        return lastFile().takeIf { it.isNotBlank() }?.substringBeforeLast('/')
    }

    /** 仅在尚无连接表时迁移 Phase3 测试配置，密码加密落盘后清掉明文残留。 */
    private fun migrateLegacyIfNeededLocked() {
        val base = legacyBaseUrl(prefs.getString(key, "[]")) { storagePrefs.webdavTestUrl.get() } ?: return
        val user = runBlocking { storagePrefs.webdavTestUser.get() }
        val pass = runBlocking { storagePrefs.webdavTestPass.get() }
        val conn = StoredConnection(
            id = UUID.randomUUID().toString().replace("-", "").take(8),
            name = "默认连接",
            baseUrl = normalizeBase(base),
            user = user.trim(),
            passEnc = WebDavCredentialCrypto.encrypt(WebDavCredentialCrypto.decryptStored(pass)),
        )
        saveLocked(listOf(conn))
        // 明文/半明文测试凭据使命完成，清掉（webdavTestUrl 保留作「上次打开路径」）
        runBlocking {
            storagePrefs.webdavTestUser.set("")
            storagePrefs.webdavTestPass.set("")
        }
        logcat(LogPriority.INFO) { "[WebDav] 已迁移 Phase3 测试配置为连接「默认连接」" }
    }

    // ------------------------------------------------------------ 工具

    private fun normalizeBase(raw: String): String =
        mihon.core.common.archive.WebDavRandomAccessSource.stripRootDot(raw.trim().trimEnd('/'))

    private fun StoredConnection.toPublic() = WebDavConnection(
        id = id,
        name = name,
        // SY: 读取出口也剥 host 尾点（FQDN 绝对名 `host.`）——存量旧连接可能存了带尾点的
        // baseUrl，保证任何读取路径拿到的都是干净的，不再依赖「保存时/请求时」才修正。
        baseUrl = mihon.core.common.archive.WebDavRandomAccessSource.stripRootDot(baseUrl),
        user = user,
        passEnc = passEnc,
        insecureTls = insecureTls,
        awaitsLogin = awaitsLogin,
    )
}
// SY <--
