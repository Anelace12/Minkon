package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.more.settings.widget.ListPreferenceWidget
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.system.IReaderPageRipple
import eu.kanade.tachiyomi.util.system.RippleSpeed
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private const val UNQUANTIZED = 0

@Composable
internal fun ReaderEinkSettings() {
    val preferences = remember { Injekt.get<UiPreferences>() }
    val einkMode by preferences.einkMode.collectAsState()
    if (!einkMode) return

    val colorEink by preferences.einkColorDisplay.collectAsState()
    Column {
        if (IReaderPageRipple.isIReader) {
            EinkRipplePreferences(preferences)
        }
        if (colorEink) {
            val grayscale by preferences.einkRenderGrayscale.collectAsState()
            val keepColor by preferences.einkKeepColorPages.collectAsState()
            SwitchPreferenceWidget(
                title = stringResource(R.string.settings_eink_render_grayscale),
                subtitle = stringResource(R.string.settings_eink_render_grayscale_summary),
                checked = grayscale,
                onCheckedChanged = preferences.einkRenderGrayscale::set,
            )
            SwitchPreferenceWidget(
                title = stringResource(R.string.settings_eink_keep_color_pages),
                subtitle = stringResource(R.string.settings_eink_keep_color_pages_summary),
                checked = keepColor,
                onCheckedChanged = preferences.einkKeepColorPages::set,
            )
        }
        EinkGrayLevelsPreference(preferences, colorEink)
    }
}

@Composable
private fun EinkRipplePreferences(preferences: UiPreferences) {
    val enabled by preferences.einkPageRipple.collectAsState()
    SwitchPreferenceWidget(
        title = stringResource(R.string.eink_native_ripple),
        subtitle = stringResource(R.string.eink_native_ripple_desc),
        checked = enabled,
        onCheckedChanged = preferences.einkPageRipple::set,
    )
    if (enabled) {
        val speed by preferences.einkRippleSpeed.collectAsState()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.eink_ripple_speed), style = MaterialTheme.typography.titleSmall)
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in RippleSpeed.entries) {
                    val label = when (choice) {
                        RippleSpeed.SLOW -> R.string.eink_ripple_slow
                        RippleSpeed.STANDARD -> R.string.eink_ripple_standard
                        RippleSpeed.FAST -> R.string.eink_ripple_fast
                    }
                    FilterChip(
                        selected = speed == choice,
                        onClick = { preferences.einkRippleSpeed.set(choice) },
                        label = { Text(stringResource(label)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EinkGrayLevelsPreference(preferences: UiPreferences, colorEink: Boolean) {
    val grayLevels by preferences.einkGrayLevels.collectAsState()
    val monochromeQuantization by preferences.einkMonochromeQuantization.collectAsState()
    val levels = UiPreferences.EINK_GRAY_LEVELS
    val unquantizedLabel = stringResource(R.string.settings_eink_gray_levels_unquantized)
    val entries = buildMap {
        if (!colorEink) put(UNQUANTIZED, unquantizedLabel)
        levels.forEach { put(it, it.toString()) }
    }
    val selectedLevel = if (colorEink || monochromeQuantization) {
        grayLevels.takeIf { it in levels } ?: preferences.einkGrayLevelsOrDefault()
    } else {
        UNQUANTIZED
    }
    ListPreferenceWidget(
        value = selectedLevel,
        title = stringResource(R.string.settings_eink_gray_levels),
        subtitle = entries.getValue(selectedLevel),
        icon = null,
        entries = entries,
        onValueChange = { level ->
            if (level != UNQUANTIZED) {
                preferences.einkGrayLevels.set(level)
            }
            if (!colorEink) {
                preferences.einkMonochromeQuantization.set(level != UNQUANTIZED)
            }
        },
    )
}
