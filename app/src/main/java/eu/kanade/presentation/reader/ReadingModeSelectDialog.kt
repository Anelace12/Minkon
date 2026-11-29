package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.reader.components.ModeSelectionDialog
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import tachiyomi.i18n.MR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.SettingsIconGrid
import tachiyomi.presentation.core.components.material.IconToggleButton
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.presentation.core.i18n.stringResource

private val ReadingModesWithoutDefault = ReadingMode.entries - ReadingMode.DEFAULT

@Composable
fun ReadingModeSelectDialog(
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
    val readingMode = remember(scope, revision, chapter, manga) { screenModel.modeAt(scope) }

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        DialogContent(
            readingMode = readingMode,
            scope = scope,
            chapterName = names.book.orEmpty(),
            seriesName = names.series.orEmpty(),
            onScopeChange = { scope = it },
            onChangeReadingMode = {
                screenModel.setModeAt(scope, it)
                onChange(it.stringRes)
                onDismissRequest()
            },
        )
    }
}

@Composable
private fun DialogContent(
    readingMode: ReadingMode,
    scope: ReaderSettingScope = ReaderSettingScope.BOOK,
    chapterName: String = "",
    seriesName: String = "",
    onScopeChange: (ReaderSettingScope) -> Unit = {},
    onChangeReadingMode: (ReadingMode) -> Unit,
) {
    var selected by remember(scope, readingMode) { mutableStateOf(readingMode) }

    ModeSelectionDialog(
        onUseDefault = { onChangeReadingMode(ReadingMode.DEFAULT) }.takeIf { scope != ReaderSettingScope.GLOBAL && readingMode != ReadingMode.DEFAULT },
        useDefaultLabel = when (scope) {
            ReaderSettingScope.BOOK -> SYMR.strings.reader_scope_follow_series
            ReaderSettingScope.SERIES -> SYMR.strings.reader_scope_follow_global
            ReaderSettingScope.GLOBAL -> null
        },
        onApply = { onChangeReadingMode(selected) },
    ) {
        ScopeSelector(scope, chapterName, seriesName, onScopeChange)
        SettingsIconGrid(MR.strings.pref_category_reading_mode) {
            items(ReadingModesWithoutDefault) { mode ->
                IconToggleButton(
                    checked = mode == selected,
                    onCheckedChange = {
                        selected = mode
                    },
                    modifier = Modifier.fillMaxWidth(),
                    imageVector = ImageVector.vectorResource(mode.iconRes),
                    title = stringResource(mode.stringRes),
                )
            }
        }
    }
}

@Composable
internal fun ScopeSelector(scope: ReaderSettingScope, chapter: String, series: String, onChange: (ReaderSettingScope) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(stringResource(SYMR.strings.reader_scope_heading), style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            for ((index, item) in ReaderSettingScope.entries.withIndex()) {
                SegmentedButton(
                    selected = item == scope, onClick = { onChange(item) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = SegmentedButtonDefaults.itemShape(index, ReaderSettingScope.entries.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.onSurface,
                        activeContentColor = MaterialTheme.colorScheme.surface,
                    ),
                    icon = {},
                ) {
                    Text(stringResource(when (item) {
                        ReaderSettingScope.BOOK -> SYMR.strings.reader_scope_book
                        ReaderSettingScope.SERIES -> SYMR.strings.reader_scope_series
                        ReaderSettingScope.GLOBAL -> SYMR.strings.reader_scope_global
                    }))
                }
            }
        }
        val description = when (scope) {
            ReaderSettingScope.BOOK -> "${stringResource(SYMR.strings.reader_scope_book)} · $chapter"
            ReaderSettingScope.SERIES -> "${stringResource(SYMR.strings.reader_scope_series)} · $series"
            ReaderSettingScope.GLOBAL -> stringResource(SYMR.strings.reader_scope_global_summary)
        }
        Text(description, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@PreviewLightDark
@Composable
private fun DialogContentPreview() {
    TachiyomiPreviewTheme {
        Surface {
            Column {
                DialogContent(
                    readingMode = ReadingMode.DEFAULT,
                    onChangeReadingMode = {},
                )

                DialogContent(
                    readingMode = ReadingMode.LEFT_TO_RIGHT,
                    onChangeReadingMode = {},
                )
            }
        }
    }
}
