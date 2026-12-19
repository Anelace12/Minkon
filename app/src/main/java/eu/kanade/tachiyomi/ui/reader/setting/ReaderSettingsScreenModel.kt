package eu.kanade.tachiyomi.ui.reader.setting

import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import kotlinx.coroutines.flow.StateFlow
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// ReaderActivity creates this with remember, outside Voyager's ScreenModelStore.
// Let the settings composables collect the existing state only while they are present.
class ReaderSettingsScreenModel(
    val readerState: StateFlow<ReaderViewModel.State>,
    val modeAt: (ReaderSettingScope) -> ReadingMode,
    val orientationAt: (ReaderSettingScope) -> ReaderOrientation,
    val inheritedModeAt: (ReaderSettingScope) -> ReadingMode,
    val inheritedOrientationAt: (ReaderSettingScope) -> ReaderOrientation,
    val setModeAt: (ReaderSettingScope, ReadingMode) -> Unit,
    val setOrientationAt: (ReaderSettingScope, ReaderOrientation) -> Unit,
    val preferences: ReaderPreferences = Injekt.get(),
)
