package app.mihonsy.komga.data.cloud115

import app.mihonsy.komga.data.webdav.WebDavCredentialCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/**
 * Komiho：115 连接存储（PreferenceStore 单键 JSON 数组，与 WebDAV/SMB 同款方案）。
 *
 * 章节 URL：`115://<connId>/<parentCid>/<pickCode>/<fileName>`
 * - `pickCode` 是 115 文件的稳定标识，**改名/移动都不变** → 历史、进度、页缓存都靠它；
 * - `parentCid` 用于「同目录其余压缩包一并建章节」（翻完自动续卷）；
 * - `fileName` 只为扩展名分流（zip 直读 / rar-7z 整本回退）。
 */
object Cloud115ConnectionStore {

    /** 单一来源：与 `core.common` 的 [mihon.core.common.archive.RemoteScheme.CLOUD115] 保持同一串。 */
    const val CONN_URL_PREFIX = mihon.core.common.archive.RemoteScheme.CLOUD115

    @Serializable
    private data class StoredConnection(
        val id: String,
        val name: String,
        /** 115 账号 id（`/open/user/info`）；章节 URL 与同步合并都用它。空 = 旧数据未取到。 */
        val userId: String = "",
        val rootCid: String = "0",
        val refreshTokenEnc: String,
        val accessToken: String = "",
        val accessExpiresAt: Long = 0L,
    )

    /** 章节 URL 拆解结果。 */
    data class ChapterRef(
        /** URL 第一段：账号级 userId（旧数据是本机 connId）。 */
        val ownerId: String,
        val parentCid: String,
        val pickCode: String,
        val fileName: String,
    )

    private val json = Json { ignoreUnknownKeys = true }

    private val prefs: PreferenceStore by lazy { Injekt.get() }

    private val key = Preference.appStateKey("cloud115_connections_v1")

    private val lock = Any()

    // ------------------------------------------------------------ 读取 / 写入

    private fun loadLocked(): MutableList<StoredConnection> {
        val raw = prefs.getString(key, "[]").get()
        return runCatching {
            json.decodeFromString<List<StoredConnection>>(raw)
        }.getOrDefault(emptyList()).toMutableList()
    }

    private fun saveLocked(list: List<StoredConnection>) {
        prefs.getString(key, "[]").set(json.encodeToString(list))
    }

    /** 全部连接（refresh_token 仍是密文）。 */
    fun all(): List<Cloud115Connection> = synchronized(lock) {
        loadLocked().map { it.toPublic() }
    }

    internal fun validAuthorization(editing: Boolean, access: String, refresh: String): Boolean =
        (editing && access.isBlank() && refresh.isBlank()) || (access.isNotBlank() && refresh.isNotBlank())

    /**
     * Changing just the label or folder works offline, preserving even a concurrent token refresh.
     * Only a verified account match can replace a grant. Unidentified legacy sources keep their
     * local history if the owner of the replacement cannot be proved.
     */
    internal fun saveForm(
        editing: Cloud115Connection?,
        name: String,
        rootCid: String,
        access: String,
        refresh: String,
        verifiedOwner: String?,
        connections: Preference<String>? = null,
        encrypt: (String) -> String = WebDavCredentialCrypto::encrypt,
    ): String = synchronized(lock) {
        require(validAuthorization(editing != null, access, refresh))
        require(if (access.isBlank()) verifiedOwner == null else !verifiedOwner.isNullOrBlank())
        val stored = connections ?: prefs.getString(key, "[]")
        val list = json.decodeFromString<List<StoredConnection>>(stored.get()).toMutableList()
        val old = editing?.let { snapshot ->
            list.single { it.id == snapshot.id }.also {
                check(it.userId == snapshot.userId && it.name == snapshot.name && normalizeCid(it.rootCid) == snapshot.rootCid)
            }
        }
        val saved = if (verifiedOwner == null) {
            requireNotNull(old).copy(name = name.trim(), rootCid = normalizeCid(rootCid))
        } else {
            val reuse = old?.takeIf { it.userId == verifiedOwner }
            StoredConnection(
                id = reuse?.id ?: UUID.randomUUID().toString().replace("-", "").take(8),
                name = name.trim(),
                userId = verifiedOwner,
                rootCid = normalizeCid(rootCid),
                refreshTokenEnc = encrypt(refresh.trim()),
                accessToken = access.trim(),
                accessExpiresAt = System.currentTimeMillis() + 110 * 60_000L,
            )
        }
        if (old != null && saved.id == old.id) {
            list[list.indexOf(old)] = saved
        } else {
            check(list.none { it.id == saved.id })
            list.add(saved)
        }
        stored.set(json.encodeToString(list))
        saved.id
    }

    fun remove(id: String): Unit = synchronized(lock) {
        val list = loadLocked()
        list.removeAll { it.id == id }
        saveLocked(list)
    }

    fun get(id: String): Cloud115Connection? = synchronized(lock) {
        loadLocked().firstOrNull { it.id == id }?.toPublic()
    }

    /**
     * 回写刷新后的令牌。
     *
     * refresh_token 是**一次性**的（新的一签发旧的立即失效），所以这里的写入必须
     * 紧跟刷新成功之后、且是原子覆盖 —— 否则进程被杀就等于该账号需要重新授权。
     */
    internal fun updateTokens(
        expected: Cloud115Connection,
        accessToken: String,
        newRefreshToken: String?,
        expiresAt: Long,
        connections: Preference<String>? = null,
    ): Boolean = synchronized(lock) {
        val stored = connections ?: prefs.getString(key, "[]")
        val list = json.decodeFromString<List<StoredConnection>>(stored.get()).toMutableList()
        // The user may have reauthorized or removed the source while this request was in flight.
        val idx = list.indexOfFirst {
            it.id == expected.id && it.userId == expected.userId &&
                it.refreshTokenEnc == expected.refreshTokenEnc && it.accessToken == expected.accessToken
        }
        if (idx < 0) return@synchronized false
        val old = list[idx]
        list[idx] = old.copy(
            accessToken = accessToken,
            accessExpiresAt = expiresAt,
            refreshTokenEnc = if (newRefreshToken.isNullOrBlank()) {
                old.refreshTokenEnc
            } else {
                WebDavCredentialCrypto.encrypt(newRefreshToken)
            },
        )
        stored.set(json.encodeToString(list))
        true
    }

    // ------------------------------------------------------------ 章节 URL

    /**
     * 构造章节 URL。
     *
     * [ownerId] 传**账号级 userId**（[Cloud115Connection.urlOwnerId]），不要传本机 id ——
     * 这是跨设备对齐历史/进度/缓存的前提。
     */
    fun toChapterUrl(ownerId: String, parentCid: String, pickCode: String, fileName: String): String =
        "$CONN_URL_PREFIX$ownerId/$parentCid/$pickCode/" +
            URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

    /** 章节 URL → 连接；先按 userId 精确匹配，再兼容旧数据的本机 id。 */
    fun match(chapterUrl: String): Cloud115Connection? = synchronized(lock) {
        findOwner(loadLocked(), chapterUrl, StoredConnection::userId, StoredConnection::id)?.toPublic()
    }

    /**
     * 与 [match] 同规则，但用调用方一次性取好的快照 —— 历史/书签列表逐行渲染时，
     * 每行都 `all()` 会重复读偏好 + 解析 JSON（与 SMB 侧的 matchIn 同一考量）。
     */
    fun matchIn(conns: List<Cloud115Connection>, chapterUrl: String): Cloud115Connection? =
        findOwner(conns, chapterUrl, Cloud115Connection::userId, Cloud115Connection::id)

    // A missing owner means the source is unavailable, even when only one account remains.
    private inline fun <T> findOwner(
        connections: List<T>,
        chapterUrl: String,
        userId: (T) -> String,
        localId: (T) -> String,
    ): T? {
        if (!chapterUrl.startsWith(CONN_URL_PREFIX)) return null
        val ownerId = chapterUrl.removePrefix(CONN_URL_PREFIX).substringBefore('/')
        if (ownerId.isBlank()) return null
        return connections.firstOrNull { userId(it) == ownerId } ?: connections.firstOrNull { localId(it) == ownerId }
    }

    /** 章节 URL → 四元组（ownerId + 父目录 + pickCode + 文件名）；格式不对返回 null。 */
    fun parseChapterUrl(chapterUrl: String): ChapterRef? {
        if (!chapterUrl.startsWith(CONN_URL_PREFIX)) return null
        val rest = chapterUrl.removePrefix(CONN_URL_PREFIX)
        // limit=4：文件名里理论上不含 '/'，但真出现时也不要把它截断成多段
        val parts = rest.split('/', limit = 4)
        if (parts.size < 4) return null
        val fileName = runCatching { URLDecoder.decode(parts[3], "UTF-8") }.getOrDefault(parts[3])
        return ChapterRef(
            ownerId = parts[0],
            parentCid = parts[1],
            pickCode = parts[2],
            fileName = fileName,
        )
    }

    // ------------------------------------------------------------ 工具

    /** 根目录/用户输入的 cid 规范化：只留数字，空 = 0。 */
    fun normalizeCid(raw: String): String =
        raw.trim().filter { it.isDigit() }.ifBlank { "0" }

    private fun StoredConnection.toPublic() = Cloud115Connection(
        id = id,
        name = name,
        userId = userId,
        rootCid = normalizeCid(rootCid),
        refreshTokenEnc = refreshTokenEnc,
        accessToken = accessToken,
        accessExpiresAt = accessExpiresAt,
    )

    // ------------------------------------------------------------ 同步（跨设备）

    /**
     * 导出给备份/同步用的连接视图：**只含身份与目录，不含任何令牌**。
     *
     * 按方案 A（每设备独立授权）：令牌进备份等于把「一次性 refresh_token」复制到多台设备上，
     * 谁先刷新谁把对方作废。同步只带 [userId]，另一台设备按它合并成同一条来源，
     * 令牌缺失时提示用户各自去 api.oplist.org 授权。
     */
    fun exportForSync(): List<Cloud115SyncConn> = synchronized(lock) {
        loadLocked().map {
            Cloud115SyncConn(
                id = it.id,
                name = it.name,
                userId = it.userId,
                rootCid = normalizeCid(it.rootCid),
            )
        }
    }

    internal fun conflictingOwners(local: List<Cloud115SyncConn>, incoming: List<Cloud115SyncConn>): Boolean {
        val owners = (local + incoming).groupBy { it.id }
        return owners.any { (_, profiles) -> profiles.map { it.userId }.distinct().size > 1 }
    }

    /**
     * 合并来自备份/同步的连接。返回备份 ID 到本机 ID 的映射，账号冲突时返回 null 且不写入。
     *
     * 主键是 [Cloud115SyncConn.userId]（账号级）：命中就保留本机 id 与令牌，只更新名称/根目录；
     * 本机没有则新建一条**无令牌**的连接（用户需要重新授权才能用）。
     *
     * 因为章节 URL 用的是 userId，历史/进度不需要改写 connId —— 这一点与 WebDAV/SMB 不同。
     */
    internal fun mergeFromSync(
        items: List<Cloud115SyncConn>,
        connections: Preference<String>? = null,
    ): Map<String, String>? {
        if (items.isEmpty()) return emptyMap()
        return synchronized(lock) {
            // A damaged local record must not turn into an empty list and lose all its tokens.
            val stored = connections ?: prefs.getString(key, "[]")
            val list = json.decodeFromString<List<StoredConnection>>(stored.get()).toMutableList()
            val local = list.map { Cloud115SyncConn(id = it.id, userId = it.userId) }
            if (conflictingOwners(local, items)) return@synchronized null
            val ids = mutableMapOf<String, String>()
            items.forEach { item ->
                val exact = list.indexOfFirst { it.id == item.id }
                val idx = if (exact >= 0 || item.userId.isBlank()) {
                    exact
                } else {
                    list.indexOfFirst { it.userId == item.userId }
                }
                if (idx >= 0) {
                    val old = list[idx]
                    ids[item.id] = old.id
                    list[idx] = old.copy(
                        name = item.name.takeIf { it.isNotBlank() } ?: old.name,
                        rootCid = normalizeCid(item.rootCid),
                    )
                } else {
                    list.add(
                        StoredConnection(
                            id = item.id.ifBlank { UUID.randomUUID().toString().replace("-", "").take(8) },
                            name = item.name,
                            userId = item.userId,
                            rootCid = normalizeCid(item.rootCid),
                            // 空凭据 = 「已同步到来源，但本机还没授权」。
                            refreshTokenEnc = "",
                        ),
                    )
                    ids[item.id] = list.last().id
                }
            }
            stored.set(json.encodeToString(list))
            ids
        }
    }
}

/**
 * 备份/同步里的 115 连接（**不含令牌**，见 [Cloud115ConnectionStore.exportForSync]）。
 */
@Serializable
data class Cloud115SyncConn(
    val id: String = "",
    val name: String = "",
    val userId: String = "",
    val rootCid: String = "0",
)
