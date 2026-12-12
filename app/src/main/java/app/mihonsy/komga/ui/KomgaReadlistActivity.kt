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
import eu.kanade.tachiyomi.R
import app.mihonsy.komga.data.KomgaPreferences
import app.mihonsy.komga.data.model.BookDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Komiho M3: readlist detail — shows the books inside a reading list.
 * Data is fetched live from Komga (GET /api/v1/readlists/{id}/books).
 * Renders the same compact BookShelfCard grid as the rest of the app so
 * the look matches the library / section-list / series-detail pages.
 */
class KomgaReadlistActivity : KomgaBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val readlistId = intent.getStringExtra("readlistId").orEmpty()
        val readlistName = intent.getStringExtra("readlistName").orEmpty()
        val client = shelfClient() ?: return
        setContent {
            KomihoTheme {
                // Komiho: 二级页面复用主界面的 rail（平板 AUTO/左/右 时），不再「全屏无导航」。
                val navPrefs = remember { KomgaPreferences(applicationContext) }
                KomgaSecondaryNavHost(navPrefs) { modifier ->
                    key(client, readlistId) { KomgaReadlistScreen(client, readlistId, readlistName, modifier) }
                }
            }
        }
    }
}

@Composable
private fun KomgaReadlistScreen(client: KomgaApiClient, readlistId: String, readlistName: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = remember { KomgaPreferences(context.applicationContext) }
    val scope = rememberCoroutineScope()

    val state = rememberListDetail(client, readlistId) { client.readlistDetails(readlistId) }
    val books = state.details?.items.orEmpty()
    val configuration = LocalConfiguration.current
    val isLandscape = remember(configuration) {
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    // Column count for this page's grid (0 = auto).
    val columns = if (isLandscape) prefs.libraryLandscapeColumns else prefs.libraryPortraitColumns
    // U3: book-level display mode (independent from the series shelf).
    val mode = LibraryDisplayMode.fromPref(prefs.bookDisplayMode)
    var displayOpen by remember { mutableStateOf(false) }
    // 长按书 → 从阅读列表移除的二次确认弹窗目标。
    var pendingRemoveBook by remember(state.revision) { mutableStateOf<BookDto?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                navigationIcon = { SecondaryBackButton() },
                title = {
                    Text(
                        state.details?.title?.takeIf(String::isNotBlank) ?: readlistName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    if (books.isNotEmpty()) {
                        ShelfDisplayOptions { displayOpen = true }
                    }
                },
            )
        },
    ) { padding ->
        ListDetailPane(state, stringResource(MR.strings.empty_readlist), Modifier.fillMaxSize().padding(padding)) {
            BookShelf(
                client = client,
                books = books,
                mode = mode,
                columns = columns,
                onBookClick = { id ->
                    val book = books.firstOrNull { it.id == id }
                    scope.launch {
                        try {
                            KomgaReaderLauncher.open(context, client, id, book)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context, R.string.dashboard_open_error, Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onBookLongClick = { id ->
                    if (state.editable) pendingRemoveBook = books.firstOrNull { it.id == id }
                    else Toast.makeText(context, R.string.list_cannot_edit, Toast.LENGTH_SHORT).show()
                },
                onDataChanged = state::refresh,
            )
        }
    }

    // 从阅读列表移除书的二次确认弹窗。
    pendingRemoveBook?.let { target ->
        val snapshot = state.details
        val title = listOfNotNull(target.titledWithNumber(), target.seriesTitle?.takeIf(String::isNotBlank))
            .distinct().joinToString(" · ")
        ListChangeConfirmation(
            client = client,
            title = R.string.confirm_remove_book_title,
            message = composeStringResource(
                R.string.confirm_remove_book_message, title,
                snapshot?.title?.takeIf(String::isNotBlank) ?: readlistName,
            ),
            action = R.string.remove,
            enabled = state.editable && target in books,
            onDismiss = { pendingRemoveBook = null },
            onConfirm = confirm@{
                if (pendingRemoveBook !== target || !state.editable) return@confirm
                pendingRemoveBook = null
                scope.launch {
                    if (snapshot == null || snapshot !== state.details) return@launch
                    val removed = state.remove(target) { members ->
                        client.removeBooksFromReadlist(
                            readlistId, listOf(target.id), expectedMembers = members, expectedName = snapshot.title,
                        )
                    }
                    if (removed) Toast.makeText(context, R.string.removed_from_readlist, Toast.LENGTH_SHORT).show()
                }
            },
        )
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
                prefs.bookDisplayMode = it.prefValue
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
}
