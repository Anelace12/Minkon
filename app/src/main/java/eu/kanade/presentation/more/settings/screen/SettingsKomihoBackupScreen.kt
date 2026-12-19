package eu.kanade.presentation.more.settings.screen

// SY --> Komiho：本地备份与恢复（自写轻量 JSON，覆盖来源列表/个性化/本地阅读历史/书签/收藏分类）
// 作为「设置」顶级入口，不再嵌套在「数据/存储」内。
// 「同步」分组为 WebDAV 同步：状态行 + 触发条件（多选）+ 立即推送/立即恢复；
// 连接配置在子屏（就地切换），统一同步模型见 [app.mihonsy.komga.data.backup.KomihoSync]。
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.res.stringResource as androidString
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.storage.MinkonFolder
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.R
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.crypto.BadPaddingException
import kotlinx.coroutines.CancellationException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import app.mihonsy.komga.data.backup.KomihoBackup
import app.mihonsy.komga.data.backup.KomihoSync
import eu.kanade.presentation.more.settings.Preference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.i18n.stringResource as ctxStringRes
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import eu.kanade.tachiyomi.util.system.toast
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object SettingsKomihoBackupScreen : SearchableSettings {

    // The picker returns before confirmation. A confirmed restore can also outlive
    // its dialog on rotation. Retain only a generation for all existing shelves.
    private val completedRestores = MutableStateFlow(0)
    internal val restoreRevision = completedRestores.asStateFlow()

    // A merge or upload may finish after rotation, with the original toast already cancelled.
    @Composable
    internal fun currentSyncSummary(prefs: PreferenceStore): String? {
        val time by remember(prefs) { prefs.getLong(KomihoSync.KEY_LAST_TIME, 0L) }.collectAsState()
        return KomihoSync.statusSummary(LocalContext.current, prefs, time)
    }

    @ReadOnlyComposable
    @Composable
    override fun getTitleRes() = MR.strings.label_backup

    @Composable
    override fun getPreferences(): List<Preference> = buildBackupPreferences()

    @Composable
    private fun buildBackupPreferences(): List<Preference> {
        val context = LocalContext.current
        val resources = LocalResources.current
        val scope = rememberCoroutineScope()
        val prefs = remember { Injekt.get<PreferenceStore>() }

        // 默认与 [KomihoSync.triggerEnabled] 的读侧保持一致（全开）：
        // 两处默认值不同的话，界面会显示「一个都没勾」而实际四个都在跑，用户一勾一保存就只剩那个。
        val triggersPref = remember { prefs.getStringSet(KomihoSync.KEY_TRIGGERS, KomihoSync.ALL_TRIGGERS.toSet()) }
        val contentPref = remember { prefs.getStringSet(KomihoSync.KEY_CONTENT, KomihoSync.DEFAULT_CONTENT) }
        // 同步默认关闭：未显式开启前开关显示为关（与 KomihoSync.syncEnabled 的缺省一致）。
        val enabledPref = remember { prefs.getBoolean(KomihoSync.KEY_ENABLED, false) }
        val syncOn by enabledPref.collectAsState()

        var showExportPwd by remember { mutableStateOf(false) }
        // Recreating the screen discards unconfirmed files. Never put decrypted data in a Bundle.
        var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
        var passwordFailed by remember { mutableStateOf(false) }
        var importName by remember { mutableStateOf<String?>(null) }
        var preview by remember { mutableStateOf<KomihoBackup.RestorePreview?>(null) }
        var restoring by remember { mutableStateOf(false) }
        var showSyncConn by remember { mutableStateOf(false) }
        var syncInFlight by remember { mutableStateOf(false) }

        var folderBackups by remember { mutableStateOf<List<UniFile>?>(null) }
        var folderError by remember { mutableStateOf<String?>(null) }
        var fileBusy by remember { mutableStateOf(false) }
        var exportId by rememberSaveable { mutableStateOf<String?>(null) }

        fun runFileJob(exporting: Boolean, job: suspend () -> Unit) {
            if (fileBusy) return
            fileBusy = true
            scope.launch(Dispatchers.IO) {
                try {
                    job()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    val label = if (exporting) MR.strings.backup_export_failed else MR.strings.backup_import_failed
                    withUIContext { context.toast(context.ctxStringRes(label, e.localizedMessage.orEmpty())) }
                } finally {
                    withUIContext { fileBusy = false }
                }
            }
        }

        suspend fun review(bytes: ByteArray, password: String?) {
            val candidate = try {
                KomihoBackup.prepareRestore(bytes, password)
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Exception) {
                // An authentication failure can also mean damaged ciphertext. Keep the same
                // archive for another password, but never show raw parser or decryption errors.
                withUIContext {
                    if (password != null && pendingImportBytes !== bytes) return@withUIContext
                    if (password != null && failure is BadPaddingException) {
                        passwordFailed = true
                    } else {
                        pendingImportBytes = null
                        context.toast(resources.getString(R.string.backup_review_error))
                    }
                }
                return
            }
            withUIContext {
                // Dismissing during verification must not reopen the restore dialog later.
                if (password != null && pendingImportBytes !== bytes) return@withUIContext
                pendingImportBytes = null
                preview = candidate
            }
        }

        fun importFile(name: () -> String?, open: () -> InputStream?) {
            runFileJob(false) {
                val displayName = runCatching { name() }.getOrNull()
                val bytes = open()?.use { it.readBytes() }
                if (bytes == null || bytes.isEmpty()) throw IOException(context.ctxStringRes(MR.strings.backup_file_empty))
                withUIContext { importName = displayName }
                if (KomihoBackup.isEncrypted(bytes)) {
                    withUIContext {
                        passwordFailed = false
                        pendingImportBytes = bytes
                    }
                } else {
                    review(bytes, null)
                }
            }
        }

        val exportLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/zip"),
        ) { uri ->
            val pending = pendingExport?.takeIf { it.first == exportId }
            if (pending != null) pendingExport = null
            exportId = null
            if (uri == null) return@rememberLauncherForActivityResult
            if (pending == null) {
                // The process was recreated while the picker was open. Never downgrade to a passwordless archive.
                context.toast(resources.getString(R.string.backup_choose_again))
                return@rememberLauncherForActivityResult
            }
            runFileJob(true) {
                val temp = File.createTempFile("manual-backup-", ".part", context.cacheDir)
                val emptyDocument = runCatching {
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize == 0L }
                }.getOrDefault(false) == true
                try {
                    temp.outputStream().use { KomihoBackup.writeBackupFile(context, pending.second, it) }
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException(resources.getString(R.string.backup_cannot_write))
                    output.use { out -> temp.inputStream().use { it.copyTo(out) } }
                } catch (e: Exception) {
                    if (emptyDocument) runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    throw e
                } finally {
                    temp.delete()
                }
                withUIContext { context.toast(context.ctxStringRes(MR.strings.backup_exported)) }
            }
        }

        val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) importFile(name = {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            }) { context.contentResolver.openInputStream(uri) }
        }

        fun chooseRestore() {
            runFileJob(false) {
                val directory = try {
                    MinkonFolder.backupDir(context)
                } catch (e: IOException) {
                    withUIContext {
                        folderError = resources.getString(R.string.backup_directory_unavailable)
                        folderBackups = emptyList()
                    }
                    return@runFileJob
                }
                if (directory == null) {
                    withUIContext { importLauncher.launch("*/*") }
                } else {
                    val result = runCatching { KomihoBackup.listBackups(directory) }
                    withUIContext {
                        folderError = if (result.isFailure) resources.getString(R.string.backup_directory_unavailable) else null
                        folderBackups = result.getOrDefault(emptyList())
                    }
                }
            }
        }

        folderBackups?.let { files ->
            AlertDialog(
                onDismissRequest = { folderBackups = null },
                title = { Text(androidString(R.string.backup_folder_title)) },
                text = {
                    if (files.isEmpty()) Text(folderError ?: androidString(R.string.backup_folder_empty))
                    else LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(files, key = { it.uri.toString() }) { file ->
                            TextButton(
                                onClick = {
                                    folderBackups = null
                                    importFile(name = { file.name }) { file.openInputStream() }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(file.name.orEmpty()) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = {
                    folderBackups = null
                    importLauncher.launch("*/*")
                }) { Text(androidString(R.string.backup_other_file)) } },
                dismissButton = { TextButton(onClick = { folderBackups = null }) { Text(stringResource(MR.strings.action_cancel)) } },
            )
        }

        if (showExportPwd) {
            PasswordDialog(
                title = stringResource(MR.strings.backup_set_password),
                placeholder = stringResource(MR.strings.backup_password_optional),
                confirmLabel = stringResource(MR.strings.komiho_backup_create),
                explanation = androidString(R.string.backup_credentials_choice),
                onConfirm = { pwd ->
                    showExportPwd = false
                    runFileJob(true) {
                        val directory = MinkonFolder.backupDir(context)
                        if (directory != null) {
                            val name = KomihoBackup.writeInDirectory(context, directory, pwd)
                            withUIContext { context.toast(resources.getString(R.string.backup_in_folder, name)) }
                        } else {
                            withUIContext {
                                val token = UUID.randomUUID().toString()
                                exportId = token
                                pendingExport = token to pwd
                                try {
                                    exportLauncher.launch(KomihoBackup.backupName(pwd))
                                } catch (e: Exception) {
                                    exportId = null
                                    pendingExport = null
                                    throw e
                                }
                            }
                        }
                    }
                },
                onDismiss = { showExportPwd = false },
            )
        }

        pendingImportBytes?.let { bytes ->
            PasswordDialog(
                title = stringResource(MR.strings.backup_enter_password),
                placeholder = stringResource(MR.strings.backup_encrypted_hint),
                confirmLabel = androidString(R.string.backup_review_action),
                passwordRequired = true,
                enabled = !fileBusy,
                failed = passwordFailed,
                onConfirm = { pwd ->
                    if (fileBusy || pendingImportBytes !== bytes) return@PasswordDialog
                    passwordFailed = false
                    runFileJob(false) { review(bytes, pwd) }
                },
                onDismiss = { pendingImportBytes = null },
            )
        }

        fun restore(candidate: KomihoBackup.RestorePreview) {
            if (fileBusy || preview !== candidate) return
            preview = null
            restoring = true
            runFileJob(false) {
                // A rotation must not cancel a confirmed import halfway through updating preferences.
                withContext(NonCancellable) {
                    try {
                        val summary = candidate.restore(context.applicationContext)
                        if (summary != null) completedRestores.update { it + 1 }
                        withUIContext {
                            if (summary == null) {
                                context.toast(context.ctxStringRes(MR.strings.komiho_sync_busy))
                                preview = candidate
                            } else {
                                context.toast(
                                    resources.getString(R.string.backup_restore_complete, summary.history, summary.bookmarks),
                                )
                            }
                        }
                    } finally {
                        withUIContext { restoring = false }
                    }
                }
            }
        }

        preview?.let { candidate ->
            RestoreDialog(
                preview = candidate,
                fileName = importName,
                enabled = !fileBusy,
                onConfirm = { restore(candidate) },
                onDismiss = { preview = null },
            )
        }
        if (restoring) {
            AlertDialog(
                onDismissRequest = {},
                text = { Text(androidString(R.string.backup_restore_progress)) },
                confirmButton = {},
            )
        }

        val needConfigText = stringResource(MR.strings.komiho_sync_need_config)

        fun manualSync(push: Boolean) {
            if (syncInFlight || KomihoSync.busy) return
            if (!KomihoSync.syncEnabled(prefs)) {
                context.toast(needConfigText)
                return
            }
            if (!KomihoSync.configured(prefs)) {
                context.toast(needConfigText)
                showSyncConn = true
                return
            }
            syncInFlight = true
            scope.launch(Dispatchers.IO) {
                val outcome = KomihoSync.sync(context.applicationContext, push) {
                    // Refresh shelves even if publication fails or this screen is recreated.
                    completedRestores.update { it + 1 }
                }
                withUIContext {
                    syncInFlight = false
                    context.toast(outcome.message)
                }
            }
        }

        // 系统返回键：处在 WebDAV 同步子屏时先退回备份页。
        BackHandler(enabled = showSyncConn) { showSyncConn = false }

        // WebDAV 同步子屏：本页由 Komga 设置页直接渲染（没有 voyager Navigator 可用），
        // 所以不 push 页面，而是就地切换成子屏的偏好列表，靠返回项/返回键退回。
        if (showSyncConn) {
            return SettingsKomihoSyncConnectionScreen.buildSyncConnectionPreferences(
                onBack = { showSyncConn = false },
            )
        }

        val configured = KomihoSync.configured(prefs)
        val statusSubtitle = currentSyncSummary(prefs)
            ?: stringResource(MR.strings.komiho_sync_status_unconfigured)

        // 本地备份归入「备份与还原」分组，与「同步」分组并列。
        return listOf(
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.komiho_backup_group),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.komiho_backup_create),
                        onClick = { if (!fileBusy) showExportPwd = true },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.komiho_backup_restore),
                        onClick = { chooseRestore() },
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(MR.strings.komiho_sync_group),
                preferenceItems = listOf(
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.komiho_sync_connection),
                        subtitle = statusSubtitle,
                        onClick = { showSyncConn = true },
                        // 行尾同步总开关：关闭后触发条件与手动同步停用，配置保留；点行仍进子屏。
                        widget = {
                            Switch(
                                checked = syncOn,
                                onCheckedChange = { v -> scope.launch { enabledPref.set(v) } },
                            )
                        },
                    ),
                    Preference.PreferenceItem.MultiSelectListPreference(
                        preference = contentPref,
                        entries = mapOf(
                            KomihoSync.CONTENT_SOURCE_CONFIG to
                                stringResource(MR.strings.komiho_sync_content_source),
                            // Komiho: 外观/主页/阅读 三项显示偏好独立成项。以前它们被「来源配置」
                            // 一把打包进同步，于是每次同步都会把本地改回远端旧值（主题每次回跳默认）。
                            // 默认不勾：设备本地口味不出本机。
                            KomihoSync.CONTENT_DISPLAY_PREFS to
                                stringResource(MR.strings.komiho_sync_content_display),
                            KomihoSync.CONTENT_KOMGA_HOME to
                                stringResource(MR.strings.komiho_sync_content_komga_home),
                            KomihoSync.CONTENT_READER_SETTINGS to
                                stringResource(MR.strings.komiho_sync_content_reader),
                            KomihoSync.CONTENT_WEBDAV_HISTORY to
                                stringResource(MR.strings.komiho_sync_content_webdav),
                            KomihoSync.CONTENT_SMB_HISTORY to
                                stringResource(MR.strings.komiho_sync_content_smb),
                        ),
                        title = stringResource(MR.strings.komiho_sync_content),
                        subtitle = null,
                        subtitleProvider = { _, _ -> null },
                        // Komiho: 这里刻意**不传 enabled** —— StatusWrapper 是
                        // AnimatedVisibility(visible = item.enabled)，传 false 会把整行隐藏掉。
                        // 内容是「配置」不是动作：同步开关关着也得能先把选项配好。
                    ),
                    Preference.PreferenceItem.MultiSelectListPreference(
                        preference = triggersPref,
                        entries = mapOf(
                            KomihoSync.TRIGGER_CHAPTER_READ to
                                stringResource(MR.strings.komiho_sync_trigger_chapter_read),
                            KomihoSync.TRIGGER_CHAPTER_OPEN to
                                stringResource(MR.strings.komiho_sync_trigger_chapter_open),
                            KomihoSync.TRIGGER_APP_START to
                                stringResource(MR.strings.komiho_sync_trigger_app_start),
                            KomihoSync.TRIGGER_FOREGROUND to
                                stringResource(MR.strings.komiho_sync_trigger_foreground),
                        ),
                        title = stringResource(MR.strings.komiho_sync_triggers),
                        // 设计约定：条目下方不显示已选项（状态/取值以外不放小字）。
                        subtitle = null,
                        subtitleProvider = { _, _ -> null },
                        // Komiho: 同「内容选择」——触发条件也是配置，不随同步开关隐藏。
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.komiho_sync_push_now),
                        // 完整同步：拉→合→推。
                        enabled = configured && syncOn && !syncInFlight,
                        onClick = { manualSync(push = true) },
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(MR.strings.komiho_sync_pull_now),
                        // 只拉合，不推送。
                        enabled = configured && syncOn && !syncInFlight,
                        onClick = { manualSync(push = false) },
                    ),
                ),
            ),
        )
    }

    private var pendingExport: Pair<String, String>? = null

    @Composable
    private fun RestoreDialog(
        preview: KomihoBackup.RestorePreview,
        fileName: String?,
        enabled: Boolean,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = onDismiss,
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        androidString(R.string.backup_review),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    if (preview.replacesKomgaAccounts) {
                        Text(
                            androidString(R.string.backup_replace_accounts, requireNotNull(preview.komgaAccounts)),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    fileName?.takeIf { it.isNotBlank() }?.let { Text(it) }
                    Text(
                        androidString(
                            R.string.backup_preview_counts,
                            preview.sources, preview.chapters, preview.history, preview.bookmarks, preview.categories,
                        ),
                    )
                    Text(androidString(R.string.backup_restore_merge))
                }
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = onConfirm) { Text(androidString(R.string.backup_restore_action)) }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }

    @Composable
    private fun PasswordDialog(
        title: String,
        placeholder: String,
        confirmLabel: String,
        explanation: String? = null,
        passwordRequired: Boolean = false,
        enabled: Boolean = true,
        failed: Boolean = false,
        onConfirm: (String) -> Unit,
        onDismiss: () -> Unit,
    ) {
        var text by remember { mutableStateOf("") }
        val titleText: @Composable () -> Unit = {
            Text(title, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        }
        val field: @Composable (Modifier) -> Unit = { modifier ->
            TextField(
                value = text,
                onValueChange = { text = it },
                enabled = enabled,
                isError = failed,
                singleLine = true,
                modifier = modifier,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                placeholder = { Text(text = placeholder, maxLines = 1) },
            )
        }
        val help: @Composable () -> Unit = {
            if (failed) {
                Text(
                    androidString(R.string.backup_password_retry),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else if (explanation != null) {
                Text(explanation, style = MaterialTheme.typography.bodyMedium)
            }
        }
        val confirm: @Composable () -> Unit = {
            TextButton(
                enabled = enabled && (!passwordRequired || text.isNotBlank()),
                onClick = {
                    onConfirm(text)
                    text = ""
                },
            ) { Text(text = confirmLabel) }
        }
        val cancel: @Composable () -> Unit = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        }
        val size = LocalWindowInfo.current.containerDpSize
        if (size.height < 480.dp && size.width >= 520.dp) {
            // Keep the password and both actions on one row above a landscape keyboard.
            Dialog(
                onDismissRequest = onDismiss,
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                Surface(
                    modifier = Modifier.systemBarsPadding().imePadding().padding(horizontal = 12.dp)
                        .widthIn(max = 600.dp).fillMaxWidth().semantics { paneTitle = title },
                    shape = MaterialTheme.shapes.extraLarge,
                ) {
                    BoxWithConstraints(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        val showTitle = maxHeight >= 128.dp
                        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (showTitle) titleText()
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                field(Modifier.weight(1f))
                                cancel()
                                confirm()
                            }
                            help()
                        }
                    }
                }
            }
        } else {
            AlertDialog(
                onDismissRequest = onDismiss,
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        titleText()
                        field(Modifier.fillMaxWidth())
                        help()
                    }
                },
                confirmButton = confirm,
                dismissButton = cancel,
            )
        }
    }

}
// SY <--
