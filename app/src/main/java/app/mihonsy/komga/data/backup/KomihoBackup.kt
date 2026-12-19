package app.mihonsy.komga.data.backup

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import android.content.Context
import com.hippo.unifile.UniFile
import android.content.SharedPreferences
import app.cash.sqldelight.async.coroutines.awaitAsList
import app.cash.sqldelight.async.coroutines.awaitAsOne
import app.cash.sqldelight.async.coroutines.awaitAsOneOrNull
import app.mihonsy.komga.applyAppLanguageToPlatform
import app.mihonsy.komga.data.DashboardPreferences
import app.mihonsy.komga.data.KomgaAuthType
import app.mihonsy.komga.data.KomgaConnection
import app.mihonsy.komga.data.KomgaCredentialCrypto
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.SourceVisibilityStore
import app.mihonsy.komga.data.selectionId
import app.mihonsy.komga.data.cloud115.Cloud115ConnectionStore
import app.mihonsy.komga.data.cloud115.Cloud115SyncConn
import app.mihonsy.komga.data.smb.SmbConnectionStore
import app.mihonsy.komga.data.webdav.WebDavConnectionStore
import app.mihonsy.komga.data.webdav.WebDavCredentialCrypto
import app.mihonsy.komga.source.KomgaSource
import eu.kanade.tachiyomi.R
import mihon.core.common.archive.WebDavRandomAccessSource
import eu.kanade.tachiyomi.source.model.UpdateStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.data.Database
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.chapter.repository.BookmarkRepository
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.category.repository.CategoryRepository
import tachiyomi.domain.history.repository.HistoryRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.SecureRandom
import java.util.Date
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Komiho 备份与恢复（自写轻量 JSON）。
 *
 * 备份范围（按用户确认）：
 *  - 来源列表：Komga 连接 + SMB/WebDAV 连接（含凭据）
 *  - 来源显隐 / 排序、聚合页每来源条数
 *  - Komga 个性化设置（整个 komga_connection SharedPreferences）
 *  - 仅 SMB / WebDAV 来源（排除本地、排除 Komga）的书 / 章节 / 阅读历史 / 按页书签 / 收藏与分类
 *    （注：本地 / WebDAV / SMB 三者共用 LocalSource.ID，靠章节/书 URL 前缀 smb://、webdav://、webdav: 区分）
 *
 * 不含：本地来源数据、Komga 服务端记录（服务器本身即真相源）、cache、下载清单。
 *
 * 凭据处理（设备内均静态加密，仅备份文件负责「出设备」那一层的保护）：
 *  - Komga 连接凭据（apiKey/username/password）设备内已由 [KomgaCredentialCrypto]
 *    静态加密（Android Keystore）；导出时先 decryptStored 还原明文入 payload，
 *    导入时若备份加密则重新 encrypt 落设备密钥（可跨设备）；
 *  - SMB/WebDAV 的 passEnc 导出时亦 decryptStored 还原明文，导入时若备份加密则重加密；
 *  - 未设密码的备份保留来源配置，省略身份验证字段；原设备已有的匹配凭据可继续使用。
 */
object KomihoBackup {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    // ---------------------------------------------------------------- 公开 API

    /**
     * 导出：返回备份信封 JSON 文本。**内容始终为明文**——
     * 加密不在这里做，而是由 [writeBackupFile] 对「压缩后的 zip 字节」整体加一次密，
     * 这样才能先压缩再加密（密文不可压缩，反过来做体积会大 4~5 倍）。
     */
    private suspend fun exportBackup(context: Context, includeCredentials: Boolean, content: Set<String>): String {
        val payload = buildPayload(context, includeCredentials, content)
        val plain = json.encodeToString(payload)
        val ver = appVersion(context)
        return json.encodeToString(
            BackupEnvelope(
                appVersion = ver,
                data = plain,
            ),
        )
    }

    /** No second provider read after confirmation. Retain neither the password nor the raw archive. */
    internal class RestorePreview(
        private val payload: BackupPayload,
        private val encrypted: Boolean,
        private val content: Set<String>,
        val komgaAccounts: Int?,
    ) {
        val replacesKomgaAccounts = komgaAccounts != null && !payload.credentialsOmitted
        val sources = (komgaAccounts ?: 0) + payload.smbConnections.size +
            payload.webDavConnections.size + payload.cloud115Connections.size
        val history = payload.localHistory.size
        val bookmarks = payload.localBookmarks.size
        val categories = payload.categories.size
        val chapters = payload.localChapters.size

        suspend fun restore(context: Context): BackupSummary? = KomihoSync.tryExclusive {
            restorePayload(context, payload, encrypted, content)
        }
    }

    internal fun prepareRestore(
        bytes: ByteArray,
        password: String?,
        content: Set<String> = KomihoSync.content(),
    ): RestorePreview {
        val selection = content.toSet()
        val payload = decodePayload(readBackupBytes(bytes, password))
        val checked = payload.checkRestoreInputs(selection)
        val komgaAccounts = checked.connections?.size
            ?: 1.takeIf { checked.entries.any { it.k == KomgaPreferences.KEY_BASE_URL && it.v.isNotBlank() } }
        return RestorePreview(payload, isEncrypted(bytes), selection, komgaAccounts)
    }

    private data class CheckedPreferences(val entries: List<PrefEntry>, val connections: List<KomgaConnection>?)

    // SharedPreferences getters reject the wrong stored type even when the text
    // parses as that type. Keep unknown legacy keys in their original supported type.
    private fun expectedType(key: String): Int? = with(KomgaPreferences) {
        when (key) {
            KEY_HOME_SECTION_LIMIT, KEY_HOME_GRID_COLUMNS, KEY_LIBRARY_PORTRAIT_COLUMNS,
            KEY_LIBRARY_LANDSCAPE_COLUMNS, KEY_CACHE_LIMIT_MB, KEY_REMOTE_FALLBACK_CONFIRM_MB -> 1
            KEY_READER_DOUBLE_PAGE, KEY_READER_PROGRESS_BUBBLE_ENABLED, KEY_SHOW_TITLES, KEY_THEME_DARK_AMOLED -> 4
            KEY_CONNECTIONS, KEY_ACTIVE_CONNECTION_ID, KEY_BASE_URL, KEY_AUTH_TYPE,
            in legacyCredentialKeys, in DISPLAY_PREF_KEYS, in KOMGA_UI_PREF_KEYS, in READER_PREF_KEYS -> 0
            else -> null
        }
    }

    /** Validate only what this operation will apply, before even the first source write.
     * Separate source kinds have independent ID namespaces. Legacy Komga entries
     * without a UUID use their endpoint, exactly as the shelf does. */
    private fun BackupPayload.checkRestoreInputs(content: Set<String>): CheckedPreferences {
        require(smbConnections.distinctBy { it.id }.size == smbConnections.size)
        require(webDavConnections.distinctBy { it.id }.size == webDavConnections.size)
        require(smbConnections.none { it.awaitsLogin && (it.user.isNotEmpty() || it.password.isNotEmpty()) })
        require(webDavConnections.none { it.awaitsLogin && (it.user.isNotEmpty() || it.password.isNotEmpty()) })
        require(cloud115Connections.distinctBy { it.id }.size == cloud115Connections.size)
        val entries = komgaPrefs.filter { includesInKomgaPrefs(it, content) }
        require(entries.distinctBy { it.k }.size == entries.size)
        for (entry in entries) {
            expectedType(entry.k)?.let { require(entry.t == it) }
            when (entry.t) {
                0 -> Unit
                1 -> entry.v.toInt()
                2 -> entry.v.toLong()
                3 -> entry.v.toFloat()
                4 -> entry.v.toBooleanStrict()
                5 -> json.decodeFromString<List<String>>(entry.v)
                else -> throw IllegalArgumentException()
            }
        }
        val connections = entries.singleOrNull { it.k == KOMGA_CONNECTIONS_KEY }?.let { entry ->
            json.decodeFromString<List<KomgaConnection>>(entry.v).also { accounts ->
                require(accounts.distinctBy { it.selectionId }.size == accounts.size)
            }
        }
        return CheckedPreferences(entries, connections)
    }

    internal class UnsupportedFormat : IOException()

    internal fun decodePayload(rawJson: String): BackupPayload {
        val envelope = json.decodeFromString<BackupEnvelope>(rawJson)
        if (envelope.format != "komiho-backup" || envelope.version != 1) throw UnsupportedFormat()
        return json.decodeFromString<BackupPayload>(envelope.data)
    }

    // ---------------------------------------------------------------- 文件容器

    /** zip 内的备份条目名（内容 = 备份信封 JSON 文本）。 */
    private const val BACKUP_ENTRY = "backup.json"

    /** 标准 zip 本地文件头魔数 `PK\x03\x04`（无密码导出）。 */
    private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

    /** 加密备份容器魔数 `KMH1`：先把整份 zip 字节压缩好，再整体 AES/GCM 加密。 */
    private val ENC_MAGIC = byteArrayOf(0x4B, 0x4D, 0x48, 0x31)

    /**
     * 导出备份文件。两种形态都是「先压缩」，故体积都约为原始 JSON 的 15~20%：
     *  - 无密码 → 标准 zip（内含 [BACKUP_ENTRY]），任何解压工具都能打开查看
     *  - 有密码 → `KMH1` 私有容器：压缩后的 zip 字节整体加密，密文同样只有压缩后的大小
     *    （对比「先加密再打包」的方案，密文不可压缩，体积会大 4~5 倍）
     */
    suspend fun writeBackupFile(
        context: Context,
        password: String?,
        os: OutputStream,
        content: Set<String> = KomihoSync.content(),
    ) {
        val text = exportBackup(context, !password.isNullOrBlank(), content)
        writeEnvelope(text, password, os)
    }

    internal fun writeEnvelope(text: String, password: String?, os: OutputStream) {
        val zipBytes = zipBytes(text)
        if (password.isNullOrBlank()) {
            os.write(zipBytes)
        } else {
            os.write(ENC_MAGIC + BackupCrypto.encryptRaw(zipBytes, password))
        }
    }

    /** Publish only after the provider has closed the entire output stream successfully. */
    suspend fun writeInDirectory(context: Context, directory: UniFile, password: String?): String {
        val name = backupName(password)
        if (directory.findFile(name) != null) throw IOException(context.getString(eu.kanade.tachiyomi.R.string.backup_name_collision))
        val partial = directory.createFile(".$name.part")
            ?: throw IOException(context.getString(eu.kanade.tachiyomi.R.string.backup_cannot_write))
        var published = false
        try {
            val output = partial.openOutputStream()
                ?: throw IOException(context.getString(eu.kanade.tachiyomi.R.string.backup_cannot_write))
            output.use { writeBackupFile(context, password, it) }
            if (directory.findFile(name) != null || !partial.renameTo(name)) {
                throw IOException(context.getString(eu.kanade.tachiyomi.R.string.backup_cannot_publish))
            }
            published = true
            return name
        } finally {
            if (!published) runCatching { partial.delete() }
        }
    }

    fun backupName(password: String?): String {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss-SSS", java.util.Locale.US).format(Date())
        val suffix = java.util.UUID.randomUUID().toString().take(8)
        val extension = if (password.isNullOrBlank()) "zip" else "kmh"
        return "Minkon-$stamp-$suffix.$extension"
    }

    fun listBackups(directory: UniFile): List<UniFile> {
        val files = directory.listFiles() ?: throw IOException("Cannot list backup directory")
        return files.filter { file ->
            val name = file.name.orEmpty()
            file.isFile && !name.startsWith('.') &&
                name.substringAfterLast('.', "").lowercase() in setOf("zip", "kmh", "komiho", "json")
        }.sortedWith(compareByDescending<UniFile> { it.lastModified() }.thenByDescending { it.name.orEmpty() })
    }

    /** 该备份文件是否为加密容器（决定导入时是否要弹密码框）。 */
    fun isEncrypted(bytes: ByteArray): Boolean = startsWith(bytes, ENC_MAGIC)

    /**
     * 读取备份文本，按文件头自动分流：
     * `KMH1` 容器（需 [password]，解密后再解压）→ 标准 zip（解压）→ 其余按纯 JSON 文本读。
     */
    fun readBackupBytes(bytes: ByteArray, password: String?): String = when {
        startsWith(bytes, ENC_MAGIC) -> {
            require(!password.isNullOrBlank()) { "该备份已加密，请输入密码" }
            val body = bytes.copyOfRange(ENC_MAGIC.size, bytes.size)
            unzipBytes(BackupCrypto.decryptRaw(body, password))
        }
        startsWith(bytes, ZIP_MAGIC) -> unzipBytes(bytes)
        else -> bytes.toString(Charsets.UTF_8)
    }

    private fun startsWith(bytes: ByteArray, magic: ByteArray): Boolean =
        bytes.size >= magic.size && bytes.copyOf(magic.size).contentEquals(magic)

    private fun zipBytes(text: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.putNextEntry(ZipEntry(BACKUP_ENTRY))
            zos.write(text.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return bos.toByteArray()
    }

    private fun unzipBytes(bytes: ByteArray): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory && entry.name == BACKUP_ENTRY) {
                    return zis.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        throw Exception("备份文件内未找到 $BACKUP_ENTRY")
    }

    // ---------------------------------------------------------------- 导出

    /**
     * `komga_connection` 里的某个键是否参与本次导出/导入 —— 由「内容选择」的开关分别管辖：
     * 外观与语言 / Komga 主页（界面显示）/ 阅读设置 各一组，其余（即连接数据）跟随「来源配置」。
     *
     * 另有 [KomgaPreferences.NEVER_SYNC_PREF_KEYS] 无条件排除（纯设备状态）。
     *
     * 导出与导入**共用这一个判据**：只在导出端过滤挡不住「远端旧快照把本地改回去」——
     * 旧备份里是带这些键的，导入端必须同样跳过。以后加分组只改这里。
     */
    internal fun includesInKomgaPrefs(entry: PrefEntry, content: Set<String>): Boolean = when (entry.k) {
        KomgaPreferences.KEY_APP_LANGUAGE ->
            KomihoSync.CONTENT_DISPLAY_PREFS in content && entry.t == 0 && KomgaPreferences.isSupportedAppLanguage(entry.v)
        in KomgaPreferences.NEVER_SYNC_PREF_KEYS -> false
        in KomgaPreferences.DISPLAY_PREF_KEYS ->
            KomihoSync.CONTENT_DISPLAY_PREFS in content
        in KomgaPreferences.KOMGA_UI_PREF_KEYS ->
            KomihoSync.CONTENT_KOMGA_HOME in content
        in KomgaPreferences.READER_PREF_KEYS ->
            KomihoSync.CONTENT_READER_SETTINGS in content
        else -> KomihoSync.CONTENT_SOURCE_CONFIG in content
    }

    // 115 与 WebDAV 共用一个历史开关。
    private fun includesHistory(url: String, content: Set<String>): Boolean = when {
        url.startsWith("smb://") -> KomihoSync.CONTENT_SMB_HISTORY in content
        url.startsWith("webdav:") || url.startsWith("115://") -> KomihoSync.CONTENT_WEBDAV_HISTORY in content
        else -> false
    }

    /** Apply the same selection in both directions, before touching the local database or issuing a PUT. */
    private fun selectedForSync(remote: BackupPayload, content: Set<String>): BackupPayload {
        val sources = KomihoSync.CONTENT_SOURCE_CONFIG in content
        val reader = KomihoSync.CONTENT_READER_SETTINGS in content
        val chapters = remote.localChapters.filter { includesHistory(it.url, content) }
        // A DAV manga can use a plain HTTP directory URL. Its chapters identify the source.
        val parents = chapters.mapTo(mutableSetOf()) { it.mangaUrl }
        fun keepManga(url: String) = includesHistory(url, content) || url in parents
        return remote.copy(
            komgaPrefs = remote.komgaPrefs.filter { includesInKomgaPrefs(it, content) },
            hudProfiles = if (reader) remote.hudProfiles else emptyMap(),
            readerTitleUseMetadata = remote.readerTitleUseMetadata.takeIf { reader },
            smbConnections = if (sources) remote.smbConnections else emptyList(),
            webDavConnections = if (sources) remote.webDavConnections else emptyList(),
            cloud115Connections = if (sources) remote.cloud115Connections else emptyList(),
            sourceVisibility = remote.sourceVisibility.takeIf { sources },
            localMangas = remote.localMangas.filter { keepManga(it.url) },
            localChapters = chapters,
            localHistory = remote.localHistory.filter { includesHistory(it.chapterUrl, content) },
            localBookmarks = remote.localBookmarks.filter { includesHistory(it.chapterUrl, content) },
            categoryLinks = remote.categoryLinks.filter { keepManga(it.mangaUrl) },
        )
    }

    internal fun syncPlan(
        remote: BackupPayload?,
        push: Boolean,
        content: Set<String>,
        smb: List<SmbStored> = emptyList(),
        dav: List<WebDavStored> = emptyList(),
        cloud: List<Cloud115SyncConn> = emptyList(),
    ): SyncPlan {
        if (remote == null) return if (push) SyncPlan() else SyncPlan(problem = SyncProblem.NO_BACKUP)
        val selected = selectedForSync(remote, content)
        if (push && selected != remote) return SyncPlan(problem = SyncProblem.CONTENT_MISMATCH)
        // The 115 store can also match a legacy device ID. Never let that fallback attach
        // the credentials on this device to a different user ID.
        if (Cloud115ConnectionStore.conflictingOwners(cloud, selected.cloud115Connections)) {
            return SyncPlan(problem = SyncProblem.ACCOUNT_CONFLICT)
        }
        try {
            selected.checkRestoreInputs(content)
        } catch (_: IllegalArgumentException) {
            // Parser messages can contain account data. Do not log or echo them.
            return SyncPlan(problem = SyncProblem.UNSUPPORTED_FORMAT)
        }
        if (push && selected.credentialsOmitted && selected.hasCompetingAliases(smb, dav)) {
            return SyncPlan(problem = SyncProblem.ACCOUNT_CONFLICT)
        }
        val safe = excludeUnmappedLogins(selected, smb, dav)
        if (push && safe != selected) return SyncPlan(problem = SyncProblem.ACCOUNT_CONFLICT)
        return SyncPlan(restore = safe)
    }

    // A re-export can contain both the original ID and its locally assigned placeholder ID.
    // File restores reserve each explicit ID. Publishing a new alias on each sync would
    // grow that list forever, so stop only when two incoming histories claim one target.
    private fun BackupPayload.hasCompetingAliases(smb: List<SmbStored>, dav: List<WebDavStored>): Boolean {
        val smbIds = smbConnections.mapTo(mutableSetOf()) { it.id }
        if (smbIds.size > 1 && smbConnections.any { item ->
                val ids = mutableMapOf<String, String>()
                mergeSmbConnections(smb, listOf(item.toStored(true, false)), true, ids, syncing = true)
                ids[item.id] in smbIds
            }
        ) return true
        val davIds = webDavConnections.mapTo(mutableSetOf()) { it.id }
        return davIds.size > 1 && webDavConnections.any { item ->
            val ids = mutableMapOf<String, String>()
            mergeWebDavConnections(dav, listOf(item.toStored(true, false)), true, ids, syncing = true)
            ids[item.id] in davIds
        }
    }

    internal fun planWithLocalAccounts(remote: BackupPayload?, push: Boolean, content: Set<String>): SyncPlan =
        syncPlan(remote, push, content, readSmbConnections(), readWebDavConnections(), Cloud115ConnectionStore.exportForSync())

    private suspend fun buildPayload(context: Context, includeCredentials: Boolean, content: Set<String>): BackupPayload {
        val prefStore = Injekt.get<PreferenceStore>()

        // Komiho: 同步内容选择（设置 → 同步 → 内容选择）。
        // 外观/主页/阅读 三项显示偏好缺省关（见 KomihoSync.DEFAULT_CONTENT），
        // 否则远端旧快照会把本地改回去。
        val includeSourceConfig = KomihoSync.CONTENT_SOURCE_CONFIG in content
        fun wantChapterUrl(url: String) = includesHistory(url, content)

        // 1) Komga 设置（komga_connection 是个大杂烩：连接数据 + 各类偏好）。
        //    各内容开关各管一组键，互不牵连（见 [includesInKomgaPrefs]）。
        //    先触发旧版明文凭据迁移（确保 connections 键存在且为加密形态），
        //    Only password-protected exports carry the authentication fields.
        KomgaPreferences(context).connections()
        val komgaPrefs = readRawPrefs(context, "komga_connection")
            .filter { it.k !in legacyCredentialKeys && includesInKomgaPrefs(it, content) }
            .let { exportKomgaConnections(it, includeCredentials) }

        // 2) SMB / WebDAV 连接（含凭据解密）
        val smbConns = if (includeSourceConfig) {
            readSmbConnections(createOrigin = !includeCredentials).map { it.forBackup(includeCredentials) }
        } else {
            emptyList()
        }
        val webDavConns = if (includeSourceConfig) {
            readWebDavConnections(createOrigin = !includeCredentials).map { it.forBackup(includeCredentials) }
        } else {
            emptyList()
        }

        // 3) 来源显隐 / 排序（属来源配置，跟随同一开关）
        val sourceVisibility = if (includeSourceConfig) {
            SourceVisibilityBackup(
                hidden = SourceVisibilityStore.hiddenIds().toList(),
                order = SourceVisibilityStore.sourceOrder(),
            )
        } else {
            null
        }

        // 4) 聚合页每来源条数
        val dashboard = readDashboard(prefStore)

        // 5) 非 Komga 本地数据（用 domain Repository，字段名与 domain 模型一致）
        val mangaRepo = Injekt.get<MangaRepository>()
        val chapterRepo = Injekt.get<ChapterRepository>()
        val historyRepo = Injekt.get<HistoryRepository>()
        val bookmarkRepo = Injekt.get<BookmarkRepository>()
        val categoryRepo = Injekt.get<CategoryRepository>()
        val komgaId = KomgaSource.ID
        // SY --> Komiho: 本地/WebDAV/SMB 三者共用 LocalSource.ID，只能靠 URL 前缀区分。
        // 先取非 Komga 全集、构建章节映射，再收窄为仅 SMB/WebDAV（排除本地）。
        val allNonKomga = mangaRepo.getAll().filter { it.source != komgaId }
        val chaptersByManga = allNonKomga.associateWith { m -> chapterRepo.getChapterByMangaId(m.id) }
        val localMangas = allNonKomga.filter { m ->
            chaptersByManga[m].orEmpty().any { isRemoteSourceUrl(it.url) && wantChapterUrl(it.url) } ||
                (isRemoteSourceUrl(m.url) && wantChapterUrl(m.url))
        }
        // chapter_id -> (mangaUrl, chapterUrl) 用于历史/书签重新关联
        val chapterRefById = mutableMapOf<Long, Pair<String, String>>()
        chaptersByManga.forEach { (m, chs) ->
            chs.forEach { c -> chapterRefById[c.id] = m.url to c.url }
        }

        val localChapters = chaptersByManga.values.flatten().mapNotNull { c ->
            val ref = chapterRefById[c.id] ?: return@mapNotNull null
            if (!wantChapterUrl(c.url)) return@mapNotNull null
            BkChapter(
                mangaUrl = ref.first,
                url = c.url, name = c.name, scanlator = c.scanlator,
                read = c.read, bookmark = c.bookmark,
                lastPageRead = c.lastPageRead, bookmarkPage = c.bookmarkPage,
                chapterNumber = c.chapterNumber, sourceOrder = c.sourceOrder,
                dateFetch = c.dateFetch, dateUpload = c.dateUpload,
                version = c.version, memo = c.memo.toString(),
                updatedAt = c.lastModifiedAt, // SY --> Komiho: 进度最后更新时间，较新胜比较基准
            )
        }

        val localHistory = localMangas.flatMap { m ->
            historyRepo.getHistoryByMangaId(m.id).mapNotNull { h ->
                val key = chapterRefById[h.chapterId] ?: return@mapNotNull null
                if (!wantChapterUrl(key.second)) return@mapNotNull null
                BkHistory(key.first, key.second, h.readAt?.time, h.readDuration, h.readAt?.time ?: 0L) // SY 较新胜基准
            }
        }

        // SY --> Komiho: 书签跨本地/WebDAV/SMB 共用 LocalSource.ID，按章节 URL 前缀排除本地
        val localBookmarks = bookmarkRepo.getBookmarksBySource(LocalSource.ID)
            .filter { isRemoteSourceUrl(it.chapterUrl) && wantChapterUrl(it.chapterUrl) }
            .map { b -> BkBookmark(b.mangaUrl, b.chapterUrl, b.page.toLong(), b.createdAt) }

        val categories = categoryRepo.getAll()
            .filter { it.id > 0 }
            .map { BkCategory(it.id, it.name, it.order.toInt(), it.flags.toInt()) }

        val categoryLinks = localMangas.flatMap { m ->
            categoryRepo.getCategoriesByMangaId(m.id)
                .filter { it.id > 0 }
                .map { BkCategoryLink(m.url, it.id) }
        }

        return BackupPayload(
            credentialsOmitted = !includeCredentials,
            readerTitleUseMetadata = if (KomihoSync.CONTENT_READER_SETTINGS in content) {
                prefStore.getBoolean(ReaderPreferences.READER_TITLE_USE_METADATA, true).get()
            } else null,
            hudProfiles = if (KomihoSync.CONTENT_READER_SETTINGS in content) {
                val all = prefStore.getAll()
                ReaderPreferences.hudProfileKeys.mapNotNull { k -> (all[k] as? String)?.let { k to it } }.toMap()
            } else emptyMap(),
            komgaPrefs = komgaPrefs,
            smbConnections = smbConns,
            webDavConnections = webDavConns,
            // 与 SMB/WebDAV 同口径：受「来源配置」开关控制（关掉就不同步来源）。
            cloud115Connections = if (includeSourceConfig) {
                Cloud115ConnectionStore.exportForSync()
            } else {
                emptyList()
            },
            sourceVisibility = sourceVisibility,
            dashboard = dashboard,
            localMangas = localMangas.map { m ->
                BkManga(
                    source = m.source, url = m.url, title = m.ogTitle,
                    artist = m.ogArtist, author = m.ogAuthor, description = m.ogDescription,
                    genre = m.ogGenre ?: emptyList(), status = m.ogStatus,
                    thumbnailUrl = m.ogThumbnailUrl, favorite = m.favorite,
                    viewerFlags = m.viewerFlags, chapterFlags = m.chapterFlags,
                    dateAdded = m.dateAdded,
                    updateStrategy = m.updateStrategy.name,
                    initialized = m.initialized, version = m.version,
                    notes = m.notes, memo = m.memo.toString(),
                )
            },
            localChapters = localChapters,
            localHistory = localHistory,
            localBookmarks = localBookmarks,
            categories = categories,
            categoryLinks = categoryLinks,
        )
    }

    /**
     * 章节/书 URL 是否为远程来源（SMB / WebDAV / 115，非本地）。
     * 本地/NAS/115 共用 LocalSource.ID，只能靠 URL 前缀区分。
     */
    private fun isRemoteSourceUrl(url: String): Boolean =
        url.startsWith("smb://") || url.startsWith("webdav://") || url.startsWith("webdav:") ||
            url.startsWith("115://")

    private fun readRawPrefs(context: Context, name: String): List<PrefEntry> {
        val all = context.getSharedPreferences(name, Context.MODE_PRIVATE).all
        return all.mapNotNull { (k, v) ->
            when (v) {
                is String -> PrefEntry(k, 0, v)
                is Int -> PrefEntry(k, 1, v.toString())
                is Long -> PrefEntry(k, 2, v.toString())
                is Float -> PrefEntry(k, 3, v.toString())
                is Boolean -> PrefEntry(k, 4, v.toString())
                is Set<*> -> PrefEntry(k, 5, json.encodeToString((v as Set<String>).toList()))
                else -> null
            }
        }
    }

    /** komga_connection 里存放连接列表的键（与 KomgaPreferences.KEY_CONNECTIONS 对应）。 */
    private const val KOMGA_CONNECTIONS_KEY = "connections"

    private val legacyCredentialKeys = setOf(
        KomgaPreferences.KEY_API_KEY, KomgaPreferences.KEY_USERNAME, KomgaPreferences.KEY_PASSWORD,
    )

    internal fun exportKomgaConnections(entries: List<PrefEntry>, includeCredentials: Boolean) = entries.map { entry ->
        if (entry.k != KOMGA_CONNECTIONS_KEY) return@map entry
        // Fail closed if a future schema cannot be decoded; never pass an unfiltered credentials blob through.
        val connections = json.decodeFromString<List<KomgaConnection>>(entry.v).map { c ->
            if (includeCredentials) c.copy(
                apiKey = KomgaCredentialCrypto.decryptStored(c.apiKey),
                username = KomgaCredentialCrypto.decryptStored(c.username),
                password = KomgaCredentialCrypto.decryptStored(c.password),
            ) else c.copy(apiKey = "", username = "", password = "")
        }
        entry.copy(v = json.encodeToString(connections))
    }

    private fun protectLegacy(secret: String, encryptedFile: Boolean, encrypt: (String) -> String): String =
        if (!encryptedFile && secret.startsWith("enc1:")) secret else encrypt(secret)

    /** A redacted profile may reuse local credentials only on its original identity and endpoint.
     * If another source occupies its id, allocate a repeatable replacement without touching that source. */
    private fun redactedTargetId(id: String, identity: List<String>, available: (String) -> Boolean): String {
        if (available(id)) return id
        var counter = 0
        while (true) {
            val seed = (listOf(id, counter.toString()) + identity).joinToString("\u0000")
            val candidate = java.util.UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
            if (available(candidate)) return candidate
            counter++
        }
    }

    /** Sync is additive. Only the explicit file restore may replace all configured accounts.
     * Inputs are decrypted for comparison only. The caller reuses the original encrypted records.
     */
    internal fun mergeSyncKomga(
        existing: List<KomgaConnection>,
        incoming: List<KomgaConnection>,
        ids: MutableMap<String, String>,
        omitted: Boolean = false,
    ): List<KomgaConnection> {
        val merged = existing.associateByTo(linkedMapOf()) { it.selectionId }
        for (item in incoming) {
            val saved = if (omitted) item.copy(apiKey = "", username = "", password = "") else item
            fun matches(old: KomgaConnection): Boolean {
                if (old.baseUrl.trimEnd('/') != saved.baseUrl.trimEnd('/') || old.authType != saved.authType) return false
                if (omitted) return true // No credentials to transfer or replace.
                return when (old.authType) {
                    KomgaAuthType.API_KEY -> old.apiKey == saved.apiKey
                    KomgaAuthType.BASIC -> old.username == saved.username &&
                        (old.username.isNotBlank() || old.password == saved.password)
                }
            }
            // Never include a password or an API key in a generated identifier.
            val alias = if (omitted) null else merged.values.singleOrNull(::matches)
            val target = alias?.selectionId ?: redactedTargetId(saved.selectionId, listOf(saved.baseUrl, saved.authType.name)) { id ->
                merged[id]?.let(::matches) ?: true
            }
            ids[saved.selectionId] = target
            if (target !in merged) merged[target] = if (target == saved.selectionId) saved else saved.copy(id = target)
        }
        return merged.values.toList()
    }

    private fun restoreKomgaConnections(
        context: Context,
        checked: CheckedPreferences,
        fileEncrypted: Boolean,
        omitted: Boolean,
        ids: MutableMap<String, String>,
        syncing: Boolean,
    ): List<PrefEntry> {
        // Migrate any flat, device-local legacy profile before comparing incoming source identities.
        val local = KomgaPreferences(context).connections()
        val prefs = context.getSharedPreferences("komga_connection", Context.MODE_PRIVATE)
        val stored = json.decodeFromString<List<KomgaConnection>>(prefs.getString(KOMGA_CONNECTIONS_KEY, null) ?: "[]")
        val entries = checked.entries
        val structured = checked.connections
        val raw = entries.associate { it.k to it.v }
        val incoming = if (structured != null) {
            structured
        } else {
            val url = raw[KomgaPreferences.KEY_BASE_URL].orEmpty()
            if (url.isBlank()) return entries.filterNot { it.k in legacyCredentialKeys }
            val id = raw[KomgaPreferences.KEY_ACTIVE_CONNECTION_ID]?.takeIf(String::isNotBlank)
                ?: java.util.UUID.nameUUIDFromBytes(url.toByteArray(Charsets.UTF_8)).toString()
            listOf(KomgaConnection(
                id = id, name = runCatching { java.net.URI(url).host }.getOrNull().orEmpty(), baseUrl = url,
                authType = app.mihonsy.komga.data.KomgaAuthType.entries.firstOrNull {
                    it.name == raw[KomgaPreferences.KEY_AUTH_TYPE]
                } ?: app.mihonsy.komga.data.KomgaAuthType.API_KEY,
                apiKey = raw[KomgaPreferences.KEY_API_KEY].orEmpty(),
                username = raw[KomgaPreferences.KEY_USERNAME].orEmpty(),
                password = raw[KomgaPreferences.KEY_PASSWORD].orEmpty(),
            ))
        }
        fun protect(c: KomgaConnection) = c.copy(
            apiKey = protectLegacy(c.apiKey, fileEncrypted, KomgaCredentialCrypto::encrypt),
            username = protectLegacy(c.username, fileEncrypted, KomgaCredentialCrypto::encrypt),
            password = protectLegacy(c.password, fileEncrypted, KomgaCredentialCrypto::encrypt),
        )
        val restored = when {
            syncing -> {
                val sealed = stored.associateBy { it.selectionId }
                mergeSyncKomga(local, incoming, ids, omitted).map { sealed[it.selectionId] ?: protect(it) }
            }
            omitted -> {
                val merged = stored.associateByTo(linkedMapOf()) { it.selectionId }
                for (c in incoming) {
                    val target = redactedTargetId(c.selectionId, listOf(c.baseUrl, c.authType.name)) { candidate ->
                        val old = merged[candidate]
                        old == null || (old.baseUrl == c.baseUrl && old.authType == c.authType)
                    }
                    val old = merged[target]
                    ids[c.selectionId] = target
                    merged[target] = c.copy(
                        id = old?.id ?: if (target == c.selectionId) c.id else target,
                        apiKey = old?.apiKey.orEmpty(),
                        username = old?.username.orEmpty(), password = old?.password.orEmpty(),
                    )
                }
                merged.values.toList()
            }
            else -> incoming.map(::protect)
        }
        val keepActive = syncing && stored.isNotEmpty()
        val result = entries.filterNot {
            it.k in legacyCredentialKeys || it.k == KOMGA_CONNECTIONS_KEY ||
                (keepActive && it.k == KomgaPreferences.KEY_ACTIVE_CONNECTION_ID)
        }.map { entry ->
            if (entry.k == KomgaPreferences.KEY_ACTIVE_CONNECTION_ID) entry.copy(v = ids[entry.v] ?: entry.v) else entry
        }.toMutableList()
        result += PrefEntry(KOMGA_CONNECTIONS_KEY, 0, json.encodeToString(restored))
        if (!keepActive && structured == null && KomgaPreferences.KEY_ACTIVE_CONNECTION_ID !in raw) {
            result += PrefEntry(KomgaPreferences.KEY_ACTIVE_CONNECTION_ID, 0, incoming.single().id)
        }
        return result
    }

    // A redacted copy can travel through another device before returning. Keep a
    // random label per local source, independent of credentials. A pending source
    // only forwards the original label until a user signs in on that device.
    private fun readSmbConnections(createOrigin: Boolean = false): List<SmbStored> =
        json.decodeFromString(SmbConnectionStore.backupSnapshot(createOrigin))

    private fun readWebDavConnections(createOrigin: Boolean = false): List<WebDavStored> =
        json.decodeFromString(WebDavConnectionStore.backupSnapshot(createOrigin))

    private fun readDashboard(prefStore: PreferenceStore): DashboardBackup {
        val all = prefStore.getAll()
        var global = DashboardPreferences.RECENT_DEFAULT
        val perSource = mutableMapOf<String, Int>()
        for ((k, v) in all) {
            if (k == "dashboard_recent_limit") {
                global = (v as? Int) ?: global
            } else if (k.startsWith("dashboard_recent_limit_")) {
                val src = k.removePrefix("dashboard_recent_limit_")
                perSource[src] = (v as? Int) ?: 0
            }
        }
        return DashboardBackup(global, perSource)
    }

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrDefault("") ?: ""

    // ---------------------------------------------------------------- 导入

    internal suspend fun restorePayload(
        context: Context,
        payload: BackupPayload,
        fileEncrypted: Boolean,
        content: Set<String>,
        syncing: Boolean = false,
    ): BackupSummary {
        val checked = payload.checkRestoreInputs(content)
        // Both file imports and sync must reject ambiguous 115 owners before changing any preferences.
        // The store checks ownership and retains the local tokens under the same lock.
        val cloudIds = Cloud115ConnectionStore.mergeFromSync(payload.cloud115Connections)
            ?: throw IOException(context.getString(R.string.backup_115_account_conflict))

        // 1) Komga 设置
        //    **导入端必须按同一判据过滤**：旧备份（以及远端已存在的快照）里带着显示偏好键，
        //    只在导出端过滤挡不住「远端旧快照把本地改回去」——那正是主题每次回跳默认的根因。
        // Credential-bearing imports encrypt incoming plaintext for the destination device.
        // Redacted snapshots can update settings without erasing a matching local sign-in.
        val prefStore = Injekt.get<PreferenceStore>()
        val komgaPrefs = checked.entries
        val komgaIdRemap = mutableMapOf<String, String>()
        restoreRawPrefs(context, "komga_connection", restoreKomgaConnections(
            context, checked, fileEncrypted, payload.credentialsOmitted, komgaIdRemap, syncing,
        ))
        if (KomihoSync.CONTENT_READER_SETTINGS in content) {
            payload.readerTitleUseMetadata?.let { prefStore.getBoolean(ReaderPreferences.READER_TITLE_USE_METADATA, true).set(it) }
            for (key in ReaderPreferences.hudProfileKeys) {
                payload.hudProfiles[key]?.let { prefStore.getString(key, "").set(it) }
            }
        }
        KomgaPreferences(context).connections()

        // 2) SMB / WebDAV 连接
        // Restore credentials by the payload's omission flag; an empty field in a redacted snapshot is not a deletion.
        // 返回值是「备份侧 connId → 本机 connId」的重映射（同路径连接合并时保留本机 id），
        // 供第 5 步改写备份里内嵌旧 id 的章节/历史/书签 URL。
        val smb = readSmbConnections()
        val dav = readWebDavConnections()
        val smbIdRemap = restoreSmbConnections(smb, payload.smbConnections, fileEncrypted, payload.credentialsOmitted, syncing)
        val webdavIdRemap = restoreWebDavConnections(dav, payload.webDavConnections, fileEncrypted, payload.credentialsOmitted, syncing)

        // 3) 来源显隐 / 排序
        val ids = SourceRemap(smbIdRemap, webdavIdRemap, komgaIdRemap, cloudIds)
        val imported = buildSet {
            payload.cloud115Connections.forEach { add(ids.source("115:${it.id}")) }
            checked.connections?.forEach { add(ids.source("komga:${it.selectionId}")) }
            payload.smbConnections.forEach { add(ids.source("smb:${it.id}")) }
            payload.webDavConnections.forEach { add(ids.source("webdav:${it.id}")) }
        }
        restoreSourceVisibility(payload.sourceVisibility?.let {
            ids.visibility(it, SourceVisibilityStore.hiddenIds(), imported)
        })

        // 4–5) Even an encrypted backup can contain history without source settings.
        val safe = excludeUnmappedLogins(payload, smb, dav)
        restoreDashboard(safe.dashboard?.let(ids::dashboard))
        val summary = restoreLocalData(safe, smbIdRemap, webdavIdRemap)
        if (komgaPrefs.any { it.k == KomgaPreferences.KEY_APP_LANGUAGE }) {
            withContext(Dispatchers.Main.immediate) { context.applicationContext.applyAppLanguageToPlatform() }
        }
        return summary
    }

    internal fun excludeUnmappedLogins(
        payload: BackupPayload,
        smb: List<SmbStored>,
        dav: List<WebDavStored>,
    ): BackupPayload {
        // The merge above verified or isolated each supplied profile. Check the original
        // backup IDs here, before remapping. A destination ID can be another source's ID.
        val smbLogins = smb.filter { it.awaitsLogin || it.user.isNotEmpty() || it.passEnc.isNotEmpty() }.map { it.id }.toSet()
        val davLogins = dav.filter { it.awaitsLogin || it.user.isNotEmpty() || it.passEnc.isNotEmpty() }.map { it.id }.toSet()
        if (smbLogins.isEmpty() && davLogins.isEmpty()) return payload
        val blockedSmb = smbLogins - payload.smbConnections.map { it.id }
        val suppliedDav = payload.webDavConnections.map { it.id }.toSet()
        val blockedSources = blockedSmb.map { "smb:$it" } + (davLogins - suppliedDav).map { "webdav:$it" }
        fun blocked(url: String) = when {
            url.startsWith(SmbConnectionStore.CONN_URL_PREFIX) -> SmbConnectionStore.extractConnId(url) in blockedSmb
            url.startsWith("webdav:") -> {
                val id = url.takeIf { it.startsWith(WebDavConnectionStore.CONN_URL_PREFIX) }
                    ?.removePrefix(WebDavConnectionStore.CONN_URL_PREFIX)?.substringBefore('/')
                // Also block stale aliases of a login in history-only imports, even
                // if the current reader would not resolve that ID automatically.
                id !in suppliedDav && WebDavConnectionStore.matchingConnections(dav, { it.id }, { it.baseUrl }, url)
                    .any { it.id in davLogins }
            }
            else -> false
        }
        val chapters = payload.localChapters.filterNot { blocked(it.mangaUrl) || blocked(it.url) }
        // WebDAV series are stored as plain HTTP directories. Keep a shared directory
        // when at least one of its chapters can still be restored.
        val orphaned = payload.localChapters.map { it.mangaUrl }.toSet() - chapters.map { it.mangaUrl }.toSet()
        return payload.copy(
            dashboard = payload.dashboard?.let { it.copy(perSource = it.perSource - blockedSources) },
            localMangas = payload.localMangas.filterNot { it.url in orphaned || blocked(it.url) },
            localChapters = chapters,
            localHistory = payload.localHistory.filterNot { blocked(it.mangaUrl) || blocked(it.chapterUrl) },
            localBookmarks = payload.localBookmarks.filterNot { blocked(it.mangaUrl) || blocked(it.chapterUrl) },
            categoryLinks = payload.categoryLinks.filterNot { it.mangaUrl in orphaned || blocked(it.mangaUrl) },
        )
    }

    private fun restoreRawPrefs(context: Context, name: String, entries: List<PrefEntry>) {
        val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        for (e in entries) {
            when (e.t) {
                0 -> editor.putString(e.k, e.v)
                1 -> editor.putInt(e.k, e.v.toInt())
                2 -> editor.putLong(e.k, e.v.toLong())
                3 -> editor.putFloat(e.k, e.v.toFloat())
                4 -> editor.putBoolean(e.k, e.v.toBoolean())
                5 -> editor.putStringSet(e.k, json.decodeFromString<List<String>>(e.v).toSet())
                else -> Unit
            }
        }
        editor.apply()
    }

    /**
     * 恢复 SMB 连接：**合并而非整表覆盖**。
     * - 本地多出来的来源保留（多机各自新增的来源互不丢失）；
     * - host、port、share、path、域及用户均相同才合并连接，其余字段以备份版本为准，但
     *   **保留本机连接 id** —— 本机既有章节 URL / 历史 / 书签都内嵌本机 id，
     *   换成备份 id 会让它们全部指向不存在的连接（真机上表现为「SMB 历史全部失效」）；
     * - 备份侧 URL 带备份 id，由 [restoreLocalData] 按返回的映射改写成本机 id。
     * - 若备份 id 与本机另一个账户或共享冲突，分配新的 id 并重映射备份章节。
     * @return 备份 connId → 本机 connId（仅两者不同时才有条目）
     */
    private suspend fun restoreSmbConnections(
        existing: List<SmbStored>,
        conns: List<SmbConn>,
        payloadIsEncrypted: Boolean,
        omitted: Boolean,
        syncing: Boolean,
    ): Map<String, String> {
        if (conns.isEmpty()) return emptyMap()
        val idRemap = mutableMapOf<String, String>()
        val backupList = conns.map { it.toStored(omitted, payloadIsEncrypted) }
        val merged = mergeSmbConnections(existing, backupList, omitted, idRemap, syncing)
        val prefStore = Injekt.get<PreferenceStore>()
        prefStore.getString(Preference.appStateKey("smb_connections_v1"), "[]")
            .set(json.encodeToString(merged))
        return idRemap
    }

    // With an empty user name the password can be the only distinguishing credential.
    private fun nasPrincipal(user: String, secret: String): String =
        if (user.isEmpty() && secret.isNotEmpty()) WebDavCredentialCrypto.decryptStored(secret).ifEmpty {
            // An unreadable password must not make the account look like a guest.
            secret
        } else ""

    internal fun mergeSmbConnections(
        existing: List<SmbStored>,
        incoming: List<SmbStored>,
        omitted: Boolean,
        idRemap: MutableMap<String, String>,
        syncing: Boolean = false,
    ): List<SmbStored> {
        fun identity(s: SmbStored) = listOf(
            s.host.lowercase(), s.port.toString(), s.share.lowercase(), s.path, s.domain.lowercase(), s.user,
            nasPrincipal(s.user, s.passEnc),
        )
        val merged = existing.associateByTo(linkedMapOf()) { it.id }
        val counts = incoming.filterNot { omitted || it.awaitsLogin }.groupingBy(::identity).eachCount()
        val reserved = incoming.mapTo(mutableSetOf()) { it.id }
        for (saved in incoming) {
            val key = identity(saved)
            val pending = omitted || saved.awaitsLogin
            val local = merged[saved.id]
            if (syncing && pending && local != null && !local.awaitsLogin &&
                saved.origin.isNotEmpty() && saved.origin == local.origin &&
                key.dropLast(2) == identity(local).dropLast(2)
            ) continue
            val sameAccount = if (!pending && counts[key] == 1) {
                merged.values.singleOrNull { !it.awaitsLogin && identity(it) == key }
            } else null
            val targetId = sameAccount?.id ?: redactedTargetId(saved.id, key.dropLast(1)) { id ->
                val old = merged[id]
                (id == saved.id || id !in reserved) &&
                    (old == null || (old.awaitsLogin == pending && (!pending || old.origin == saved.origin) && identity(old) == key))
            }
            if (targetId != saved.id) idRemap[saved.id] = targetId
            if ((!pending && !syncing) || targetId !in merged) {
                merged[targetId] = saved.copy(
                    id = targetId, awaitsLogin = pending, origin = merged[targetId]?.origin ?: saved.origin,
                )
            }
        }
        return merged.values.toList()
    }

    /**
     * 恢复 WebDAV 连接：按地址和账号匹配、保留本机 id，
     * 并保留各连接的「忽略 HTTPS 证书校验」开关。
     */
    private suspend fun restoreWebDavConnections(
        existing: List<WebDavStored>,
        conns: List<WebDavConn>,
        payloadIsEncrypted: Boolean,
        omitted: Boolean,
        syncing: Boolean,
    ): Map<String, String> {
        if (conns.isEmpty()) return emptyMap()
        val idRemap = mutableMapOf<String, String>()
        val backupList = conns.map { it.toStored(omitted, payloadIsEncrypted) }
        val merged = mergeWebDavConnections(existing, backupList, omitted, idRemap, syncing)
        val prefStore = Injekt.get<PreferenceStore>()
        prefStore.getString(Preference.appStateKey("webdav_connections_v1"), "[]")
            .set(json.encodeToString(merged))
        return idRemap
    }

    internal fun mergeWebDavConnections(
        existing: List<WebDavStored>,
        incoming: List<WebDavStored>,
        omitted: Boolean,
        idRemap: MutableMap<String, String>,
        syncing: Boolean = false,
    ): List<WebDavStored> {
        // The host is case-insensitive, but DAV paths and user names need not be.
        fun identity(c: WebDavStored): List<String> {
            val url = c.baseUrl.trim().trimEnd('/')
            val normalized = runCatching { WebDavRandomAccessSource.normalizeUrl(url) }.getOrDefault(url)
            return listOf(normalized, c.user, nasPrincipal(c.user, c.passEnc))
        }

        val merged = existing.associateByTo(linkedMapOf()) { it.id }
        val counts = incoming.filterNot { omitted || it.awaitsLogin }.groupingBy(::identity).eachCount()
        val reserved = incoming.mapTo(mutableSetOf()) { it.id }
        for (saved in incoming) {
            // An ordinary guest connection and an imported profile awaiting login
            // may have identical credentials but they own different histories.
            if (omitted || saved.awaitsLogin) {
                val local = merged[saved.id]
                if (syncing && local != null && !local.awaitsLogin && local.baseUrl == saved.baseUrl &&
                    saved.origin.isNotEmpty() && saved.origin == local.origin
                ) continue
                val targetId = redactedTargetId(saved.id, listOf(saved.baseUrl)) { id ->
                    val old = merged[id]
                    (id == saved.id || id !in reserved) && (old == null || (old.awaitsLogin &&
                        old.origin == saved.origin && old.baseUrl == saved.baseUrl &&
                        old.user.isEmpty() && old.passEnc.isEmpty()))
                }
                if (targetId != saved.id) idRemap[saved.id] = targetId
                if (targetId !in merged) merged[targetId] = saved.copy(id = targetId, awaitsLogin = true)
                continue
            }
            val key = identity(saved)
            val sameAccount = if (counts[key] == 1) {
                merged.values.singleOrNull { !it.awaitsLogin && identity(it) == key }
            } else null
            val targetId = sameAccount?.id ?: redactedTargetId(saved.id, key.dropLast(1)) { id ->
                (id == saved.id || id !in reserved) &&
                    (merged[id]?.let { !it.awaitsLogin && identity(it) == key } ?: true)
            }
            if (targetId != saved.id) idRemap[saved.id] = targetId
            if (!syncing || targetId !in merged) {
                merged[targetId] = saved.copy(id = targetId, origin = merged[targetId]?.origin ?: saved.origin)
            }
        }
        return merged.values.toList()
    }

    /** Remap incoming IDs exactly once. A destination can itself be another incoming key. */
    internal class SourceRemap(
        private val smb: Map<String, String>,
        private val dav: Map<String, String>,
        private val komga: Map<String, String> = emptyMap(),
        private val cloud: Map<String, String> = emptyMap(),
    ) {
        fun source(id: String): String = when {
            id.startsWith("115:") -> cloud[id.substringAfter(':')]?.let { "115:$it" } ?: id
            id.startsWith("komga:") -> komga[id.substringAfter(':')]?.let { "komga:$it" } ?: id
            id.startsWith("smb:") -> smb[id.substringAfter(':')]?.let { "smb:$it" } ?: id
            id.startsWith("webdav:") -> dav[id.substringAfter(':')]?.let { "webdav:$it" } ?: id
            else -> id
        }

        fun visibility(saved: SourceVisibilityBackup, localHidden: Set<String>, imported: Set<String>): SourceVisibilityBackup {
            val localOnly = localHidden.filter {
                ':' in it && it !in imported
            }
            return SourceVisibilityBackup(
                (saved.hidden.map(::source) + localOnly).distinct(),
                saved.order.map(::source).distinct(),
            )
        }

        fun dashboard(saved: DashboardBackup) = saved.copy(perSource = saved.perSource.mapKeys { source(it.key) })
    }

    private fun restoreSourceVisibility(vis: SourceVisibilityBackup?) {
        if (vis == null) return
        val currentHidden = SourceVisibilityStore.hiddenIds()
        // 先恢复显隐集合为精确备份值
        for (id in currentHidden) {
            if (id !in vis.hidden) SourceVisibilityStore.setVisible(id, true)
        }
        for (id in vis.hidden) {
            SourceVisibilityStore.setVisible(id, false)
        }
        SourceVisibilityStore.setSourceOrder(vis.order)
    }

    private suspend fun restoreDashboard(dash: DashboardBackup?) {
        if (dash == null) return
        val prefStore = Injekt.get<PreferenceStore>()
        prefStore.getInt("dashboard_recent_limit", DashboardPreferences.RECENT_DEFAULT).set(dash.global)
        for ((src, value) in dash.perSource) {
            prefStore.getInt("dashboard_recent_limit_$src", -1).set(value)
        }
        // bump 版本号，让已打开的聚合页立即刷新
        val verPref = prefStore.getInt("dashboard_recent_version", 0)
        verPref.set(verPref.get() + 1)
    }

    private suspend fun restoreLocalData(
        payload: BackupPayload,
        smbIdRemap: Map<String, String>,
        webdavIdRemap: Map<String, String>,
    ): BackupSummary {
        val mangaRepo = Injekt.get<MangaRepository>()
        val chapterRepo = Injekt.get<ChapterRepository>()
        val db = Injekt.get<Database>()

        // 连接合并时保留了本机 id，备份里的章节/书签 URL 仍带备份侧 connId —— 导入前统一改写，
        // 否则这批记录会指向不存在的连接（历史/书签打不开）。未发生重映射时原样返回。
        fun remapUrl(url: String): String {
            if (url.startsWith(SmbConnectionStore.CONN_URL_PREFIX)) {
                val newId = smbIdRemap[SmbConnectionStore.extractConnId(url)] ?: return url
                return SmbConnectionStore.toChapterUrl(newId, SmbConnectionStore.extractRelPath(url))
            }
            if (url.startsWith(WebDavConnectionStore.CONN_URL_PREFIX)) {
                val oldId = url.removePrefix(WebDavConnectionStore.CONN_URL_PREFIX).substringBefore('/')
                val newId = webdavIdRemap[oldId] ?: return url
                return WebDavConnectionStore.toChapterUrl(newId, WebDavConnectionStore.extractFullUrl(url))
            }
            return url
        }
        val mangas = payload.localMangas.map { it.copy(url = remapUrl(it.url)) }
        val chapters = payload.localChapters.map {
            it.copy(url = remapUrl(it.url), mangaUrl = remapUrl(it.mangaUrl))
        }
        val history = payload.localHistory.map {
            it.copy(mangaUrl = remapUrl(it.mangaUrl), chapterUrl = remapUrl(it.chapterUrl))
        }
        val bookmarks = payload.localBookmarks.map {
            it.copy(mangaUrl = remapUrl(it.mangaUrl), chapterUrl = remapUrl(it.chapterUrl))
        }

        val mangaIdByUrl = mutableMapOf<String, Long>()
        for (b in mangas) {
            val inserted = mangaRepo.insertNetworkManga(listOf(buildManga(b))).firstOrNull() ?: continue
            mangaIdByUrl[b.url] = inserted.id
        }

        val chapterIdByKey = mutableMapOf<Pair<String, String>, Long>()
        for (b in chapters) {
            val mangaId = mangaIdByUrl[b.mangaUrl] ?: continue
            val existing = chapterRepo.getChapterByUrlAndMangaId(b.url, mangaId)
            // SY --> Komiho: 较新胜——备份进度更新时间晚于本地最后修改才覆盖进度字段
            val ch = if (existing == null) {
                chapterRepo.addAll(listOf(buildChapter(mangaId, b)))
                chapterRepo.getChapterByUrlAndMangaId(b.url, mangaId)
            } else {
                if (b.updatedAt > existing.lastModifiedAt) {
                    chapterRepo.update(
                        ChapterUpdate(
                            id = existing.id,
                            read = b.read,
                            bookmark = b.bookmark,
                            lastPageRead = b.lastPageRead,
                            bookmarkPage = b.bookmarkPage,
                        ),
                    )
                }
                existing
            } ?: continue
            chapterIdByKey[b.mangaUrl to b.url] = ch.id
        }

        var historyCount = 0
        var bookmarkCount = 0
        db.transaction {
            for (h in history) {
                val chId = chapterIdByKey[h.mangaUrl to h.chapterUrl] ?: continue
                // SY --> Komiho: 较新胜——仅当备份阅读时间不早于本地时才覆盖
                val backupLast = h.lastRead ?: 0L
                // 异步驱动（generateAsync）必须用 await 扩展，同步 executeAs* 会直接抛错
                val local = db.historyQueries.getHistoryByChapterId(chId).awaitAsOneOrNull()
                if (local == null) {
                    db.historyQueries.upsert(chId, Date(backupLast), h.timeRead)
                    historyCount++
                } else if (backupLast >= (local.last_read?.time ?: 0L)) {
                    // 覆盖 last_read；time_read 传 0 避免与本地累计时长重复累加
                    db.historyQueries.upsert(chId, Date(backupLast), 0L)
                    historyCount++
                }
            }
            for (bk in bookmarks) {
                val chId = chapterIdByKey[bk.mangaUrl to bk.chapterUrl] ?: continue
                if (db.bookmarksQueries.countByChapterAndPage(chId, bk.page).awaitAsOne() == 0L) {
                    db.bookmarksQueries.insert(chId, bk.page, bk.createdAt)
                    bookmarkCount++
                }
            }

            val oldToNew = mutableMapOf<Long, Long>()
            val localCategories = db.categoriesQueries.getCategories().awaitAsList()
                .filter { it.id > 0 }.groupBy { it.name }.mapValues { (_, rows) -> rows.map { it.id }.toMutableList() }
            for (c in payload.categories) {
                val matches = localCategories[c.name]
                val existingId = matches?.firstOrNull { it == c.id } ?: matches?.firstOrNull()
                if (existingId != null) {
                    matches?.remove(existingId)
                    oldToNew[c.id] = existingId
                } else {
                    val newId = db.categoriesQueries.insert(c.name, c.sort.toLong(), c.flags.toLong(), 1L, 0L, 0L).awaitAsOne()
                    if (newId > 0) oldToNew[c.id] = newId
                }
            }

            val linksByManga = payload.categoryLinks.groupBy { remapUrl(it.mangaUrl) }
            for ((mangaUrl, links) in linksByManga) {
                val mangaId = mangaIdByUrl[mangaUrl] ?: continue
                // The join table has no unique constraint. A retry must not add duplicate
                // memberships or bump the manga version for an already restored link.
                val existing = db.categoriesQueries.getCategoriesByMangaId(mangaId).awaitAsList().mapTo(mutableSetOf()) { it.id }
                for (link in links) {
                    val catId = oldToNew[link.categoryId] ?: continue
                    if (!existing.add(catId)) continue
                    db.mangas_categoriesQueries.insert(mangaId, catId)
                }
            }
        }

        return BackupSummary(
            mangas = payload.localMangas.size,
            chapters = payload.localChapters.size,
            history = historyCount,
            bookmarks = bookmarkCount,
            categories = payload.categories.size,
        )
    }

    private fun buildManga(b: BkManga): Manga = Manga.create().copy(
        id = 0,
        source = b.source,
        favorite = b.favorite,
        lastUpdate = 0L,
        nextUpdate = 0L,
        fetchInterval = -1,
        dateAdded = b.dateAdded,
        viewerFlags = b.viewerFlags,
        chapterFlags = b.chapterFlags,
        coverLastModified = 0L,
        url = b.url,
        ogTitle = b.title,
        ogArtist = b.artist,
        ogAuthor = b.author,
        ogThumbnailUrl = b.thumbnailUrl,
        ogDescription = b.description,
        ogGenre = b.genre.ifEmpty { null },
        ogStatus = b.status,
        updateStrategy = runCatching { UpdateStrategy.valueOf(b.updateStrategy) }
            .getOrDefault(UpdateStrategy.ALWAYS_UPDATE),
        initialized = b.initialized,
        lastModifiedAt = 0L,
        favoriteModifiedAt = null,
        version = b.version,
        notes = b.notes,
        memo = runCatching { json.decodeFromString<JsonObject>(b.memo) }.getOrDefault(JsonObject(emptyMap())),
    )

    private fun buildChapter(mangaId: Long, b: BkChapter): Chapter = Chapter.create().copy(
        id = -1,
        mangaId = mangaId,
        read = b.read,
        bookmark = b.bookmark,
        lastPageRead = b.lastPageRead,
        bookmarkPage = b.bookmarkPage,
        dateFetch = b.dateFetch,
        sourceOrder = b.sourceOrder,
        url = b.url,
        name = b.name,
        dateUpload = b.dateUpload,
        chapterNumber = b.chapterNumber,
        scanlator = b.scanlator,
        lastModifiedAt = 0L,
        version = b.version,
        memo = runCatching { json.decodeFromString<JsonObject>(b.memo) }.getOrDefault(JsonObject(emptyMap())),
    )

    // ---------------------------------------------------------------- 加密

    private object BackupCrypto {
        private const val ITERATIONS = 120_000
        private const val KEY_BITS = 256
        private const val GCM_IV = 12
        private const val GCM_TAG = 128
        private const val SALT_BYTES = 16

        /** [encryptRaw] 的逆操作。 */
        fun decryptRaw(body: ByteArray, password: String): ByteArray {
            require(body.size > SALT_BYTES + GCM_IV + GCM_TAG / 8) { "备份文件已损坏或长度不足" }
            val salt = body.copyOfRange(0, SALT_BYTES)
            val iv = body.copyOfRange(SALT_BYTES, SALT_BYTES + GCM_IV)
            val ct = body.copyOfRange(SALT_BYTES + GCM_IV, body.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(
                    Cipher.DECRYPT_MODE,
                    SecretKeySpec(deriveKey(password, salt), "AES"),
                    GCMParameterSpec(GCM_TAG, iv),
                )
            }
            return cipher.doFinal(ct)
        }

        /**
         * 加密原始字节 → `[salt 16B][iv 12B][密文]`，**不做 base64**（省掉 33% 体积膨胀）。
         * 密文不可压缩，所以调用方必须先压缩再调这里。
         */
        fun encryptRaw(plain: ByteArray, password: String): ByteArray {
            val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
            val iv = ByteArray(GCM_IV).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(deriveKey(password, salt), "AES"),
                    GCMParameterSpec(GCM_TAG, iv),
                )
            }
            return salt + iv + cipher.doFinal(plain)
        }

        private fun deriveKey(password: String, salt: ByteArray): ByteArray {
            val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }
    }

    // ---------------------------------------------------------------- 数据结构

    @Serializable
    data class BackupEnvelope(
        val format: String = "komiho-backup",
        val version: Int = 1,
        val appVersion: String = "",
        // 加密不在信封层：见 [writeBackupFile]，整份 zip 字节在外层一次性加密。
        val data: String = "",
    )

    @Serializable
    data class BackupPayload(
        val credentialsOmitted: Boolean = false,
        val hudProfiles: Map<String, String> = emptyMap(),
        val readerTitleUseMetadata: Boolean? = null,
        val komgaPrefs: List<PrefEntry> = emptyList(),
        val smbConnections: List<SmbConn> = emptyList(),
        val webDavConnections: List<WebDavConn> = emptyList(),
        /**
         * Komiho: 115 原生来源的连接（**只含 userId / 名称 / 根目录，不含任何令牌**）。
         *
         * refresh_token 是一次性的：放进备份等于复制到多台设备，谁先刷新谁把别人作废。
         * 因此同步只带账号身份，另一台设备按 [Cloud115SyncConn.userId] 合并成同一条来源，
         * 令牌缺省时提示各自去 api.oplist.org 授权。
         */
        val cloud115Connections: List<Cloud115SyncConn> = emptyList(),
        val sourceVisibility: SourceVisibilityBackup? = null,
        val dashboard: DashboardBackup? = null,
        val localMangas: List<BkManga> = emptyList(),
        val localChapters: List<BkChapter> = emptyList(),
        val localHistory: List<BkHistory> = emptyList(),
        val localBookmarks: List<BkBookmark> = emptyList(),
        val categories: List<BkCategory> = emptyList(),
        val categoryLinks: List<BkCategoryLink> = emptyList(),
    )

    @Serializable
    data class PrefEntry(val k: String, val t: Int, val v: String)

    @Serializable
    data class SmbConn(
        val id: String, val name: String, val host: String, val port: Int,
        val share: String, val path: String, val domain: String, val user: String,
        val password: String,
        val awaitsLogin: Boolean = false,
        val origin: String = "",
    ) {
        internal fun toStored(omitted: Boolean, encrypted: Boolean) = SmbStored(
            id, name, host, port, share, path, domain, if (omitted) "" else user,
            passEnc = if (omitted) "" else protectLegacy(password, encrypted, WebDavCredentialCrypto::encrypt),
            awaitsLogin = omitted || awaitsLogin,
            origin = if (omitted || awaitsLogin) origin else "",
        )
    }

    @Serializable
    data class WebDavConn(
        val id: String, val name: String, val baseUrl: String, val user: String, val password: String,
        val insecureTls: Boolean = false,
        val awaitsLogin: Boolean = false,
        val origin: String = "",
    ) {
        internal fun toStored(omitted: Boolean, encrypted: Boolean) = WebDavStored(
            id, name, baseUrl, if (omitted) "" else user,
            passEnc = if (omitted) "" else protectLegacy(password, encrypted, WebDavCredentialCrypto::encrypt),
            insecureTls = insecureTls, awaitsLogin = omitted || awaitsLogin,
            origin = if (omitted || awaitsLogin) origin else "",
        )
    }

    @Serializable
    internal data class SmbStored(
        val id: String, val name: String, val host: String, val port: Int,
        val share: String, val path: String, val domain: String, val user: String, val passEnc: String,
        val awaitsLogin: Boolean = false,
        val origin: String = "",
    ) {
        fun forBackup(includeCredentials: Boolean) = SmbConn(
            id, name, host, port, share, path, domain, if (includeCredentials) user else "",
            password = if (includeCredentials) WebDavCredentialCrypto.decryptStored(passEnc) else "",
            awaitsLogin = awaitsLogin,
            origin = if (includeCredentials && !awaitsLogin) "" else origin,
        )
    }

    @Serializable
    internal data class WebDavStored(
        val id: String, val name: String, val baseUrl: String, val user: String, val passEnc: String,
        val insecureTls: Boolean = false,
        val awaitsLogin: Boolean = false,
        val origin: String = "",
    ) {
        fun forBackup(includeCredentials: Boolean) = WebDavConn(
            id, name, baseUrl, if (includeCredentials) user else "",
            password = if (includeCredentials) WebDavCredentialCrypto.decryptStored(passEnc) else "",
            insecureTls = insecureTls, awaitsLogin = awaitsLogin,
            origin = if (includeCredentials && !awaitsLogin) "" else origin,
        )
    }

    @Serializable
    data class SourceVisibilityBackup(val hidden: List<String>, val order: List<String>)

    @Serializable
    data class DashboardBackup(val global: Int, val perSource: Map<String, Int>)

    @Serializable
    data class BkManga(
        val source: Long, val url: String, val title: String,
        val artist: String? = null, val author: String? = null,
        val description: String? = null, val genre: List<String> = emptyList(),
        val status: Long = 0, val thumbnailUrl: String? = null,
        val favorite: Boolean = false, val viewerFlags: Long = 0,
        val chapterFlags: Long = 0, val dateAdded: Long = 0,
        val updateStrategy: String = "ALWAYS_UPDATE", val initialized: Boolean = false,
        val version: Long = 1, val notes: String = "", val memo: String = "{}",
    )

    @Serializable
    data class BkChapter(
        val mangaUrl: String, val url: String, val name: String,
        val scanlator: String? = null, val read: Boolean = false,
        val bookmark: Boolean = false, val lastPageRead: Long = 0,
        val bookmarkPage: Long = 0, val chapterNumber: Double = 0.0,
        val sourceOrder: Long = 0, val dateFetch: Long = 0, val dateUpload: Long = 0,
        val version: Long = 1, val memo: String = "{}",
        // SY --> Komiho: 进度最后更新时间（来自 chapters.last_modified_at），导入较新胜比较基准
        val updatedAt: Long = 0,
    )

    @Serializable
    data class BkHistory(
        val mangaUrl: String, val chapterUrl: String,
        val lastRead: Long? = null, val timeRead: Long = 0,
        // SY --> Komiho: 较新胜比较基准（同 lastRead，避免 null 比较），导入时取较晚者
        val updatedAt: Long = 0,
    )

    @Serializable
    data class BkBookmark(
        val mangaUrl: String, val chapterUrl: String, val page: Long, val createdAt: Long,
    )

    @Serializable
    data class BkCategory(val id: Long, val name: String, val sort: Int, val flags: Int)

    @Serializable
    data class BkCategoryLink(val mangaUrl: String, val categoryId: Long)

    /** 恢复统计（用于 UI 提示）。 */
    @Serializable
    data class BackupSummary(
        val mangas: Int, val chapters: Int, val history: Int,
        val bookmarks: Int, val categories: Int,
    ) {
        override fun toString(): String =
            "已恢复：书 $mangas · 章节 $chapters · 历史 $history · 书签 $bookmarks · 分类 $categories"
    }
}
