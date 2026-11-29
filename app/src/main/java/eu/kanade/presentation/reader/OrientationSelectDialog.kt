package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.reader.components.ModeSelectionDialog
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.ui.reader.setting.ReaderOrientation
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.SettingsIconGrid
import tachiyomi.presentation.core.components.material.IconToggleButton
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.i18n.stringResource

private val ReaderOrientationsWithoutDefault = ReaderOrientation.entries - ReaderOrientation.DEFAULT

@Composable
fun OrientationSelectDialog(
    onDismissRequest: () -> Unit,
    screenModel: ReaderSettingsScreenModel,
    onChange: (StringResource) -> Unit,
) {
    val revision by screenModel.scopeRevision.collectAsState()
    val chapter by screenModel.chapterFlow.collectAsState()
    val manga by screenModel.mangaFlow.collectAsState()
    val metadata by screenModel.preferences.readerTitleUseMetadata.collectAsState()
    val names = rememberReaderTitles(manga, chapter?.chapter?.name, chapter?.chapter?.url, chapter?.chapter?.memo, metadata)
    var scope by rememberSaveable { mutableStateOf(ReaderSettingScope.BOOK) }
    val orientation = remember(scope, revision, chapter, manga) { screenModel.orientationAt(scope) }

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        DialogContent(
            orientation = orientation,
            scope = scope,
            chapterName = names.book.orEmpty(),
            seriesName = names.series.orEmpty(),
            onScopeChange = { scope = it },
            onChangeOrientation = {
                screenModel.setOrientationAt(scope, it)
                onChange(it.stringRes)
                onDismissRequest()
            },
        )
    }
}

@Composable
private fun DialogContent(
    orientation: ReaderOrientation,
    scope: ReaderSettingScope = ReaderSettingScope.BOOK,
    chapterName: String = "",
    seriesName: String = "",
    onScopeChange: (ReaderSettingScope) -> Unit = {},
    onChangeOrientation: (ReaderOrientation) -> Unit,
) {
    var selected by remember(scope, orientation) { mutableStateOf(orientation) }

    ModeSelectionDialog(
        onUseDefault = {
            onChangeOrientation(
                ReaderOrientation.DEFAULT,
            )
        }.takeIf { scope != ReaderSettingScope.GLOBAL && orientation != ReaderOrientation.DEFAULT },
        useDefaultLabel = when (scope) {
            ReaderSettingScope.BOOK -> SYMR.strings.reader_scope_follow_series
            ReaderSettingScope.SERIES -> SYMR.strings.reader_scope_follow_global
            ReaderSettingScope.GLOBAL -> null
        },
        onApply = { onChangeOrientation(selected) },
    ) {
        ScopeSelector(scope, chapterName, seriesName, onScopeChange)
        SettingsIconGrid(MR.strings.rotation_type) {
            items(ReaderOrientationsWithoutDefault) { mode ->
                IconToggleButton(
                    checked = mode == selected,
                    onCheckedChange = {
                        selected = mode
                    },
                    modifier = Modifier.fillMaxWidth(),
                    imageVector = mode.icon,
                    title = stringResource(mode.stringRes),
                )
            }
        }
    }
}

@PreviewLightDark
@Composable
private fun DialogContentPreview() {
    TachiyomiPreviewTheme {
        Surface {
            Column {
                DialogContent(
                    orientation = ReaderOrientation.DEFAULT,
                    onChangeOrientation = {},
                )

                DialogContent(
                    orientation = ReaderOrientation.FREE,
                    onChangeOrientation = {},
                )
            }
        }
    }
}
