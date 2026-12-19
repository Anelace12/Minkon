package eu.kanade.presentation.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.reader.components.ModeSelectionDialog
import eu.kanade.presentation.reader.settings.ReaderOption
import eu.kanade.presentation.reader.settings.ReadingModeOptions
import eu.kanade.presentation.theme.TachiyomiPreviewTheme
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingScope
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsScreenModel
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState

@Composable
fun ReadingModeSelectDialog(
    onDismissRequest: () -> Unit,
    screenModel: ReaderSettingsScreenModel,
    onChange: (StringResource) -> Unit,
) {
    val reader by screenModel.readerState.collectAsState()
    val revision = reader.scopeRevision
    val chapter = reader.currentChapter
    val manga = reader.manga
    val metadata by screenModel.preferences.readerTitleUseMetadata.collectAsState()
    val names = rememberReaderTitles(manga, chapter?.chapter?.name, chapter?.chapter?.url, chapter?.chapter?.memo, metadata)
    var scope by rememberSaveable { mutableStateOf(ReaderSettingScope.BOOK) }
    val global by screenModel.preferences.defaultReadingMode.collectAsState()
    val autoWebtoon by screenModel.preferences.useAutoWebtoon.collectAsState()
    val readingMode = remember(scope, revision, chapter, manga, global) { screenModel.modeAt(scope) }
    val inherited = remember(scope, revision, chapter, manga, global, autoWebtoon, reader.viewer) {
        screenModel.inheritedModeAt(scope)
    }

    AdaptiveSheet(onDismissRequest = onDismissRequest) {
        DialogContent(
            readingMode = readingMode,
            inherited = inherited,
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
    inherited: ReadingMode,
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
        ReadingModeOptions(scope, selected, inherited, showDefault = readingMode == ReadingMode.DEFAULT) {
            selected = it
        }
    }
}

@Composable
internal fun ScopeSelector(scope: ReaderSettingScope, chapter: String, series: String, onChange: (ReaderSettingScope) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(stringResource(SYMR.strings.reader_scope_heading), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (item in ReaderSettingScope.entries) {
                val name = when (item) {
                    ReaderSettingScope.BOOK -> SYMR.strings.reader_scope_book
                    ReaderSettingScope.SERIES -> SYMR.strings.reader_scope_series
                    ReaderSettingScope.GLOBAL -> SYMR.strings.reader_scope_global
                }
                ReaderOption(
                    selected = item == scope,
                    onClick = { onChange(item) },
                    modifier = Modifier.weight(1f),
                    fill = true,
                    label = { Text(stringResource(name)) },
                )
            }
        }
        val description = when (scope) {
            ReaderSettingScope.BOOK -> "${stringResource(SYMR.strings.reader_scope_book)} · $chapter"
            ReaderSettingScope.SERIES -> "${stringResource(SYMR.strings.reader_scope_series)} · $series"
            ReaderSettingScope.GLOBAL -> stringResource(SYMR.strings.reader_scope_global_summary)
        }
        Text(description, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@PreviewLightDark
@Composable
private fun DialogContentPreview() {
    TachiyomiPreviewTheme {
        Surface {
            Column {
                DialogContent(
                    inherited = ReadingMode.RIGHT_TO_LEFT,
                    readingMode = ReadingMode.DEFAULT,
                    onChangeReadingMode = {},
                )

                DialogContent(
                    inherited = ReadingMode.RIGHT_TO_LEFT,
                    readingMode = ReadingMode.LEFT_TO_RIGHT,
                    onChangeReadingMode = {},
                )
            }
        }
    }
}
