package app.mihonsy.komga.ui

import android.content.res.Configuration
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource as composeStringResource
import androidx.compose.ui.text.style.TextOverflow
import app.mihonsy.komga.data.KomgaApiClient
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.SeriesDto
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Komiho M3: collection detail — series inside a Komga collection.
 *
 * Resolve the collection's seriesIds in their original order.
 */
class KomgaCollectionActivity : KomgaBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val collectionId = intent.getStringExtra("collectionId").orEmpty()
        val collectionName = intent.getStringExtra("collectionName").orEmpty()
        val client = shelfClient() ?: return
        setContent {
            KomihoTheme {
                // Komiho: 二级页面复用主界面的 rail（平板 AUTO/左/右 时），不再「全屏无导航」。
                val navPrefs = remember { KomgaPreferences(applicationContext) }
                KomgaSecondaryNavHost(navPrefs) { modifier ->
                    key(client, collectionId) { KomgaCollectionScreen(client, collectionId, collectionName, modifier) }
                }
            }
        }
    }
}

@Composable
private fun KomgaCollectionScreen(client: KomgaApiClient, collectionId: String, collectionName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }
    val scope = rememberCoroutineScope()

    val state = rememberListDetail(client, collectionId) { client.collectionDetails(collectionId) }
    val seriesList = state.details?.items.orEmpty()
    val configuration = LocalConfiguration.current
    val isLandscape = remember(configuration) {
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    // Column count for this page's grid (0 = auto).
    val columns = if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns
    // U3: shared display mode (live from prefs).
    val mode = LibraryDisplayMode.fromPref(prefs.libraryDisplayMode)
    var displayOpen by remember { mutableStateOf(false) }
    var pendingRemove by remember(state.revision) { mutableStateOf<SeriesDto?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                title = {
                    Text(
                        state.details?.title?.takeIf(String::isNotBlank) ?: collectionName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (seriesList.isNotEmpty()) {
                        ShelfDisplayOptions { displayOpen = true }
                    }
                },
            )
        },
    ) { padding ->
        ListDetailPane(state, stringResource(MR.strings.empty_collection), Modifier.fillMaxSize().padding(padding)) {
            SeriesShelf(
                client = client,
                series = seriesList,
                mode = mode,
                columns = columns,
                onSeriesClick = { seriesId ->
                    context.startActivity(
                        android.content.Intent(context, KomgaSeriesActivity::class.java)
                            .putExtra(KomgaSeriesActivity.EXTRA_SEARCH_ACCOUNT, client.readerScope)
                            .putExtra("seriesId", seriesId),
                    )
                },
                onSeriesLongClick = { id ->
                    if (state.editable) pendingRemove = seriesList.firstOrNull { it.id == id }
                    else Toast.makeText(context, R.string.list_cannot_edit, Toast.LENGTH_SHORT).show()
                },
            )
        }
    }

    var dialogMode by remember { mutableStateOf(mode) }
    var dialogColumns by remember {
        mutableStateOf(if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns)
    }
    if (displayOpen) {
        DisplaySettingsDialog(
            displayMode = dialogMode,
            onModeChange = {
                dialogMode = it
                prefs.libraryDisplayMode = it.prefValue
            },
            columnCount = dialogColumns,
            isLandscape = isLandscape,
            onColumnChange = {
                dialogColumns = it
                if (isLandscape) prefs.libraryLandscapeColumns = it else prefs.libraryPortraitColumns = it
            },
            onDismiss = { displayOpen = false },
        )
    }

    // 从收藏移除 series 的二次确认弹窗。
    pendingRemove?.let { target ->
        val snapshot = state.details
        ListChangeConfirmation(
            client = client,
            title = R.string.confirm_remove_title,
            message = composeStringResource(
                R.string.confirm_remove_series_message, KomgaTitles.series(target),
                snapshot?.title?.takeIf(String::isNotBlank) ?: collectionName,
            ),
            action = R.string.remove,
            enabled = state.editable && target in seriesList,
            onDismiss = { pendingRemove = null },
            onConfirm = confirm@{
                if (pendingRemove !== target || !state.editable) return@confirm
                pendingRemove = null
                scope.launch {
                    if (snapshot == null || snapshot !== state.details) return@launch
                    val removed = state.remove(target) { members ->
                        client.removeSeriesFromCollection(
                            collectionId, target.id, expectedMembers = members, expectedName = snapshot.title,
                        )
                    }
                    if (removed) Toast.makeText(context, R.string.removed_from_collection, Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}
