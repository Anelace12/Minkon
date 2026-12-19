package app.mihonsy.komga.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.hippo.unifile.UniFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import tachiyomi.domain.storage.service.StoragePreferences
import tachiyomi.source.local.io.LocalSourceFileSystem
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.IOException

internal data class LocalRoot(val directory: UniFile?)

/** An empty directory is a successful listing. A missing or incomplete cursor is
 * not, even if a provider would turn the failed query into an empty fallback. */
internal inline fun <E> localDirectoryEntries(
    tree: Boolean,
    direct: () -> List<E>?,
    documents: () -> List<E>?,
): List<E> {
    val entries = if (tree) {
        try {
            documents()
        } catch (_: UnsupportedOperationException) {
            direct()
        }
    } else {
        direct()
    }
    return entries ?: throw IOException("Directory unavailable")
}

internal fun localRootChanges(source: Flow<String>, storage: Flow<String>, volume: Flow<String>) =
    combine(source, storage, volume) { folder, base, drive -> Triple(folder, base, drive) }
        .distinctUntilChanged()

/** Only composed by a visible local pane. A pending SAF query is distinct from a
 * completed query with no readable folder, including after a permission change. */
@Composable
internal fun rememberLocalRoot(permissionRevision: Int): LocalRoot? {
    var result by remember(permissionRevision) { mutableStateOf<LocalRoot?>(null) }
    LaunchedEffect(permissionRevision) {
        val storage = Injekt.get<StoragePreferences>()
        val fs = Injekt.get<LocalSourceFileSystem>()
        localRootChanges(
            storage.localSourceRoot.changes(),
            storage.minkonRoot.changes(),
            storage.localBrowseRootPath.changes(),
        ).collectLatest {
            result = null
            result = withContext(Dispatchers.IO) {
                val root = try {
                    fs.getBaseDirectory()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A removable volume or document grant can disappear while queried.
                    null
                }
                LocalRoot(root)
            }
        }
    }
    return result
}
