package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource as androidString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.TabbedDialog
import eu.kanade.presentation.components.TabbedDialogPaddings
import eu.kanade.presentation.reader.HudReading
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Composable
internal fun readerSheetBorder(eink: Boolean): BorderStroke? =
    if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface) else null

@Composable
internal fun ReaderSettingsDialog(
    hudPreview: HudReading?,
    onDismissRequest: () -> Unit,
    onMenuVisibilityChange: (Boolean) -> Unit,
    screenModel: ReaderSettingsScreenModel,
    capture: suspend () -> android.graphics.Bitmap,
) {
    val einkMode by remember { Injekt.get<UiPreferences>() }.einkMode.collectAsState()
    val tabTitles = buildList {
        add(androidString(R.string.ui_tab_read))
        add(androidString(R.string.ui_tab_display))
        add(androidString(R.string.ui_tab_image))
        if (einkMode) add(androidString(R.string.ui_tab_panel))
        add(androidString(R.string.ui_tab_more))
    }
    val pagerState = rememberPagerState { tabTitles.size }
    // On short landscape windows the scope selector otherwise takes the entire
    // first screen. Leave space for the current mode without shrinking the controls.
    val compactHeight = LocalConfiguration.current.screenHeightDp < 480

    TabbedDialog(
        modifier = Modifier.fillMaxHeight(if (compactHeight) 0.96f else 0.75f),
        onDismissRequest = onDismissRequest,
        tabTitles = tabTitles,
        pagerState = pagerState,
        animateTabChanges = !einkMode,
        compactLabels = true,
        border = readerSheetBorder(einkMode),
    ) { page ->
        // Only the selected page controls the shared dialog window. Keep the E Ink
        // backdrop steady so switching tabs doesn't repaint the manga underneath.
        if (page == pagerState.currentPage) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            val preview = einkMode || page == 2
            LaunchedEffect(window, preview) {
                window?.setDimAmount(if (preview) 0f else 0.5f)
                onMenuVisibilityChange(!preview)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(vertical = if (compactHeight) 4.dp else TabbedDialogPaddings.Vertical)
                .then(if (page == 0) Modifier else Modifier.verticalScroll(rememberScrollState())),
        ) {
            when (page) {
                0 -> ReadingModePage(screenModel)
                1 -> GeneralPage(screenModel, hudPreview)
                2 -> {
                    var enhance by rememberSaveable { mutableStateOf(false) }
                    ReaderOptionRow(modifier = Modifier.selectableGroup()) {
                        ReaderOption(
                            selected = !enhance,
                            onClick = { enhance = false },
                            label = { Text(stringResource(MR.strings.custom_filter)) },
                        )
                        ReaderOption(
                            selected = enhance,
                            onClick = { enhance = true },
                            label = { Text(androidString(R.string.ui_image_enhance)) },
                        )
                    }
                    if (enhance) ImageEnhancementPage(screenModel, capture) else ColorFilterPage(screenModel)
                }
                tabTitles.lastIndex -> AdvancedReaderSettings(screenModel)
                else -> PanelSettings(screenModel)
            }
        }
    }
}
