package app.mihonsy.komga.ui

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.mihonsy.komga.data.remote.CacheInventory
import coil3.ImageLoader
import coil3.imageLoader
import coil3.memory.MemoryCache
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Use the loader that owns komga_covers. Unlinking its directory underneath
 * DiskLruCache loses the journal and leaves later cover writes unindexed.
 */
internal fun previewCacheBytes(clear: Boolean, loader: () -> ImageLoader): Long? {
    return try {
        val images = loader()
        val disk = images.diskCache ?: return null
        if (clear) {
            disk.clear()
            // MangaKeyer and MangaCoverKeyer scope these previews by source.
            images.memoryCache?.let { memory ->
                memory.keys.filter { it.key.startsWith("komga:") }.forEach { memory.remove(it) }
            }
        }
        disk.size
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

@Composable
internal fun KomgaPreviewPreference() {
    val app = LocalContext.current.applicationContext
    CachePreference(R.string.settings_preview_images, R.string.preview_clear_detail, Icons.Filled.Delete) { clear ->
        CacheUsage(previewCacheBytes(clear) { app.imageLoader })
    }
}

internal enum class StorageCache { Remote, Covers }

/** Coil also holds downloaded covers and reader thumbnails, including offline Komga pages. */
internal fun evictFileCovers(memory: MemoryCache, roots: List<File>) {
    val paths = roots.map { it.absolutePath + File.separator }
    memory.keys.filter { key ->
        val value = key.key
        val path = "/" + value.removePrefix("file:").trimStart('/')
        value.startsWith("local-cover:") || value.startsWith("smb-cover:") ||
            paths.any(path::startsWith)
    }.forEach { memory.remove(it) }
}

@Composable
internal fun StorageCachePreference(kind: StorageCache) {
    val app = LocalContext.current.applicationContext
    val covers = kind == StorageCache.Covers
    CachePreference(
        title = if (covers) R.string.storage_cover_cache else R.string.storage_webdav_cache,
        detail = if (covers) R.string.cover_clear_detail else R.string.remote_clear_detail,
    ) { clear ->
        val roots = if (covers) {
            CacheInventory.coverRoots(app.filesDir, app.cacheDir)
        } else {
            CacheInventory.remoteRoots(app.cacheDir)
        }
        val inventory = CacheInventory.scan(roots)
        if (!clear || !inventory.complete) {
            CacheUsage(inventory.bytes.takeIf { inventory.complete })
        } else {
            val freed = inventory.remove()
            if (covers) {
                app.imageLoader.memoryCache?.let { evictFileCovers(it, roots) }
            }
            val after = CacheInventory.scan(roots)
            CacheUsage(after.bytes.takeIf { after.complete }, freed)
        }
    }
}

internal fun storageMegabytes(input: String, maximum: Int): Int? =
    input.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()?.takeIf { it in 0..maximum }

@Composable
internal fun CacheMegabytesDialog(
    @StringRes title: Int,
    @StringRes detail: Int,
    initial: Int,
    maximum: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var input by rememberSaveable(initial, maximum) { mutableStateOf(initial.toString()) }
    val value = storageMegabytes(input, maximum)
    val compact = LocalWindowInfo.current.containerDpSize.height < 480.dp
    AlertDialog(
        onDismissRequest = onDismiss,
        title = if (compact) null else ({ Text(stringResource(title)) }),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    isError = value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.storage_cache_limit_input)) },
                    supportingText = if (value != null) null else ({
                        Text(stringResource(R.string.storage_cache_limit_range, maximum))
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(stringResource(detail), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                enabled = value != null,
                onClick = {
                    if (value == null) return@TextButton
                    onSave(value)
                    onDismiss()
                    Toast.makeText(
                        context, resources.getString(R.string.storage_cache_limit_saved, value), Toast.LENGTH_SHORT,
                    ).show()
                },
            ) { Text(stringResource(R.string.storage_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.storage_cancel)) }
        },
    )
}

private data class CacheUsage(val remaining: Long?, val freed: Long? = null)

@Composable
private fun CachePreference(
    title: Int,
    detail: Int,
    icon: ImageVector? = null,
    inspect: (clear: Boolean) -> CacheUsage,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var used by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var confirming by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    suspend fun inspectCache(clear: Boolean): CacheUsage = withContext(Dispatchers.IO) {
        try {
            inspect(clear)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CacheUsage(null)
        }
    }

    LaunchedEffect(context) {
        used = inspectCache(clear = false).remaining
        loading = false
    }
    TextPreferenceWidget(
        title = stringResource(title),
        subtitle = when {
            loading -> stringResource(R.string.cache_measuring)
            clearing -> stringResource(R.string.cache_clearing)
            else -> used?.let { stringResource(R.string.storage_cache_usage, formatCacheSize(it)) }
                ?: stringResource(R.string.cache_size_unavailable)
        },
        icon = icon,
        onPreferenceClick = if (loading || clearing) null else ({ confirming = true }),
    )
    if (!confirming) return

    AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(detail), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = {
                if (clearing) return@TextButton
                confirming = false
                clearing = true
                scope.launch {
                    try {
                        val result = inspectCache(clear = true)
                        used = result.remaining
                        val message = when {
                            result.remaining == null -> resources.getString(R.string.cache_clear_failed)
                            result.remaining > 0 -> resources.getString(R.string.cache_clear_remaining)
                            result.freed != null -> resources.getString(R.string.storage_cache_cleared, formatCacheSize(result.freed))
                            else -> resources.getString(R.string.settings_cover_cache_cleared)
                        }
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    } finally {
                        clearing = false
                    }
                }
            }) { Text(stringResource(R.string.clear)) }
        },
        dismissButton = {
            TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.storage_cancel)) }
        },
    )
}

private fun formatCacheSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(Locale.getDefault(), "%.2f GB", bytes / 1073741824.0)
    bytes >= 1L shl 20 -> String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576.0)
    bytes >= 1L shl 10 -> String.format(Locale.getDefault(), "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
