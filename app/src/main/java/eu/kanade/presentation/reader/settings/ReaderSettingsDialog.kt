package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
fun ReaderSettingsDialog(
    onDismissRequest: () -> Unit,
    onMenuVisibilityChange: (Boolean) -> Unit,
    screenModel: ReaderSettingsScreenModel,
    capture: suspend () -> android.graphics.Bitmap,
) {
    val tabTitles = listOf(
        stringResource(MR.strings.pref_category_reading_mode),
        stringResource(MR.strings.pref_image_enhancement_group),
        stringResource(MR.strings.pref_category_general),
        stringResource(MR.strings.custom_filter),
    )
    val pagerState = rememberPagerState { tabTitles.size }

    val einkMode by remember { Injekt.get<UiPreferences>() }.einkMode.collectAsState()

    TabbedDialog(
        modifier = Modifier.fillMaxHeight(0.75f),
        onDismissRequest = onDismissRequest,
        tabTitles = tabTitles,
        pagerState = pagerState,
        animateTabChanges = !einkMode,
    ) { page ->
        // Only the selected page controls the shared dialog window. Keep the E Ink
        // backdrop steady so switching tabs doesn't repaint the manga underneath.
        if (page == pagerState.currentPage) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            val preview = einkMode || page == 3
            LaunchedEffect(window, preview) {
                window?.setDimAmount(if (preview) 0f else 0.5f)
                onMenuVisibilityChange(!preview)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = TabbedDialogPaddings.Vertical)
                .verticalScroll(rememberScrollState()),
        ) {
            when (page) {
                0 -> ReadingModePage(screenModel)
                1 -> ImageEnhancementPage(screenModel, capture)
                2 -> GeneralPage(screenModel)
                3 -> ColorFilterPage(screenModel)
            }
        }
    }
}
