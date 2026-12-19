package eu.kanade.presentation.reader.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.reader.HudReading
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import eu.kanade.tachiyomi.ui.reader.viewer.pager.L2RPagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.R2LPagerViewer
import eu.kanade.tachiyomi.util.system.hasDisplayCutout
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.SliderItem
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private val themes = listOf(
    MR.strings.black_background to ReaderPreferences.ReaderTheme.BLACK,
    MR.strings.gray_background to ReaderPreferences.ReaderTheme.GRAY,
    MR.strings.white_background to ReaderPreferences.ReaderTheme.WHITE,
    // Komiho: 羊皮纸/牛皮纸为纸化档位——页面白场映射为纸色，与容器纸纹衬底同色衔接
    MR.strings.parchment_background to ReaderPreferences.ReaderTheme.PARCHMENT,
    MR.strings.kraft_background to ReaderPreferences.ReaderTheme.KRAFT,
)

private val flashColors = listOf(
    MR.strings.pref_flash_style_black to ReaderPreferences.FlashColor.BLACK,
    MR.strings.pref_flash_style_white to ReaderPreferences.FlashColor.WHITE,
    MR.strings.pref_flash_style_white_black to ReaderPreferences.FlashColor.WHITE_BLACK,
)

@Composable
internal fun ColumnScope.GeneralPage(screenModel: ReaderSettingsScreenModel, hudPreview: HudReading?) {
    val uiPreferences = remember { Injekt.get<UiPreferences>() }
    val einkMode by uiPreferences.einkMode.collectAsState()

    ReaderHudEditorButton(screenModel.preferences, einkMode, hudPreview)
    val monochrome = monochromeEinkActive()
    if (monochrome || !einkMode) {
        val themePref = if (monochrome) screenModel.preferences.monochromeBackground else screenModel.preferences.readerTheme
        val readerTheme by themePref.collectAsState()
        ReaderOptionRow(MR.strings.pref_reader_theme) {
            themes.filter { !monochrome || it.second in 0..2 }.forEach { (labelRes, value) ->
                ReaderOption(
                    selected = readerTheme == value,
                    onClick = { themePref.set(value) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }

    val titlePref = screenModel.preferences.readerTitleUseMetadata
    val showMetadata by titlePref.collectAsState()
    ReaderOptionRow(SYMR.strings.reader_title_source) {
        for ((value, label) in listOf(true to SYMR.strings.reader_title_metadata, false to SYMR.strings.reader_title_filename)) {
            ReaderOption(
                selected = showMetadata == value,
                onClick = { titlePref.set(value) },
                label = { Text(stringResource(label)) },
            )
        }
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_fullscreen),
        pref = screenModel.preferences.fullscreen,
    )

    val isFullscreen by screenModel.preferences.fullscreen.collectAsState()
    if (LocalActivity.current?.hasDisplayCutout() == true && isFullscreen) {
        CheckboxItem(
            label = stringResource(MR.strings.pref_cutout_short),
            pref = screenModel.preferences.drawUnderCutout,
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_keep_screen_on),
        pref = screenModel.preferences.keepScreenOn,
    )
    if (!einkMode) FlashSettings(screenModel)
}

@Composable
internal fun ColumnScope.AdvancedReaderSettings(screenModel: ReaderSettingsScreenModel) {
    val verticalNavigatorModes by screenModel.preferences.verticalNavigator.collectAsState()

    ReaderOptionRow(MR.strings.pref_vertical_navigator) {
        ReadingMode.entries.filter { it != ReadingMode.DEFAULT }.forEach { mode ->
            ReaderOption(
                selected = verticalNavigatorModes.contains(mode),
                role = androidx.compose.ui.semantics.Role.Checkbox,
                onClick = {
                    val newModes = if (verticalNavigatorModes.contains(mode)) {
                        verticalNavigatorModes - mode
                    } else {
                        verticalNavigatorModes + mode
                    }
                    screenModel.preferences.verticalNavigator.set(newModes)
                },
                label = { Text(stringResource(mode.stringRes)) },
            )
        }
    }

    if (verticalNavigatorModes.isNotEmpty()) {
        val verticalNavigatorHeightPref = screenModel.preferences.verticalNavigatorHeight
        val verticalNavigatorHeight by verticalNavigatorHeightPref.collectAsState()

        CheckboxItem(
            label = stringResource(MR.strings.pref_webtoon_vertical_navigator_on_left),
            pref = screenModel.preferences.verticalNavigatorOnLeft,
        )

        SliderItem(
            label = stringResource(MR.strings.pref_vertical_navigator_height),
            value = verticalNavigatorHeight,
            valueRange = 65..100,
            steps = 6,
            onChange = { verticalNavigatorHeightPref.set(it) },
        )
    }

    CheckboxItem(
        label = stringResource(MR.strings.pref_read_with_long_tap),
        pref = screenModel.preferences.readWithLongTap,
    )

    CheckboxItem(
        label = stringResource(MR.strings.pref_always_show_chapter_transition),
        pref = screenModel.preferences.alwaysShowChapterTransition,
    )

    // SY -->
    CheckboxItem(
        label = stringResource(SYMR.strings.auto_webtoon_mode),
        pref = screenModel.preferences.useAutoWebtoon,
    )
    // SY <--
}

@Composable
internal fun ColumnScope.PanelSettings(screenModel: ReaderSettingsScreenModel) {
    val viewer = screenModel.readerState.collectAsState().value.viewer
    ReaderEinkSettings(inReader = true, showRipple = viewer is L2RPagerViewer || viewer is R2LPagerViewer)
    FlashSettings(screenModel)
}

@Composable
private fun ColumnScope.FlashSettings(screenModel: ReaderSettingsScreenModel) {
    val flashPageState by screenModel.preferences.flashOnPageChange.collectAsState()

    val flashMillisPref = screenModel.preferences.flashDurationMillis
    val flashMillis by flashMillisPref.collectAsState()

    val flashIntervalPref = screenModel.preferences.flashPageInterval
    val flashInterval by flashIntervalPref.collectAsState()

    val flashColorPref = screenModel.preferences.flashColor
    val flashColor by flashColorPref.collectAsState()

    CheckboxItem(
        label = stringResource(MR.strings.pref_flash_page),
        pref = screenModel.preferences.flashOnPageChange,
    )
    if (flashPageState) {
        SliderItem(
            value = flashMillis / ReaderPreferences.MILLI_CONVERSION,
            valueRange = 1..15,
            label = stringResource(MR.strings.pref_flash_duration),
            valueString = stringResource(MR.strings.pref_flash_duration_summary, flashMillis),
            onChange = { flashMillisPref.set(it * ReaderPreferences.MILLI_CONVERSION) },
            pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        SliderItem(
            value = flashInterval,
            valueRange = 1..10,
            label = stringResource(MR.strings.pref_flash_page_interval),
            valueString = pluralStringResource(MR.plurals.pref_pages, flashInterval, flashInterval),
            onChange = {
                flashIntervalPref.set(it)
            },
            pillColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        ReaderOptionRow(MR.strings.pref_flash_with) {
            flashColors.map { (labelRes, value) ->
                ReaderOption(
                    selected = flashColor == value,
                    onClick = { flashColorPref.set(value) },
                    label = { Text(stringResource(labelRes)) },
                )
            }
        }
    }
}
