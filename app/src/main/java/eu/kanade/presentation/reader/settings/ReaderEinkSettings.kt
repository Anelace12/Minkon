package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.more.settings.widget.ListPreferenceWidget
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.util.eink.EinkGray
import eu.kanade.tachiyomi.util.system.IReaderPageRipple
import eu.kanade.tachiyomi.util.system.RippleSpeed
import tachiyomi.core.common.preference.Preference
import tachiyomi.presentation.core.components.CheckboxItem
import tachiyomi.presentation.core.components.HeadingItem
import tachiyomi.presentation.core.components.SettingsChipRow
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private const val UNQUANTIZED = 0

@Composable
internal fun ReaderEinkSettings(inReader: Boolean = false, showRipple: Boolean = true) {
    val preferences = remember { Injekt.get<UiPreferences>() }
    val einkMode by preferences.einkMode.collectAsState()
    if (!einkMode) return

    val colorEink by preferences.einkColorDisplay.collectAsState()
    Column {
        if (IReaderPageRipple.isIReader) {
            val panel by IReaderPageRipple.capabilities.collectAsState()
            LaunchedEffect(Unit) { withContext(Dispatchers.IO) { IReaderPageRipple.detect() } }
            panel?.let { available ->
                PanelStatus(if (available.fullRefresh) R.string.ui_hardware_refresh else R.string.ui_software_refresh)
                if (showRipple) {
                    if (available.ripple) EinkRipplePreferences(preferences, inReader)
                    else PanelStatus(R.string.ui_ripple_unavailable)
                }
            }
        }
        if (colorEink) {
            EinkToggle(
                title = stringResource(R.string.settings_eink_render_grayscale),
                subtitle = stringResource(R.string.settings_eink_render_grayscale_summary),
                preference = preferences.einkRenderGrayscale,
                inReader = inReader,
            )
            val grayscale by preferences.einkRenderGrayscale.collectAsState()
            if (!grayscale) return@Column
            EinkToggle(
                title = stringResource(R.string.settings_eink_keep_color_pages),
                subtitle = stringResource(R.string.settings_eink_keep_color_pages_summary),
                preference = preferences.einkKeepColorPages,
                inReader = inReader,
            )
        }
        EinkGrayLevelsPreference(preferences, colorEink, inReader)
        val quantization by if (colorEink) {
            preferences.einkRenderGrayscale.collectAsState()
        } else {
            preferences.einkMonochromeQuantization.collectAsState()
        }
        if (quantization) {
            EinkGrayCurvePreference(preferences, inReader)
        }
    }
}

@Composable
private fun PanelStatus(label: Int) {
    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun EinkRipplePreferences(preferences: UiPreferences, inReader: Boolean) {
    val enabled by preferences.einkPageRipple.collectAsState()
    EinkToggle(
        title = stringResource(R.string.eink_native_ripple),
        subtitle = stringResource(R.string.eink_native_ripple_desc),
        preference = preferences.einkPageRipple,
        inReader = inReader,
    )
    if (enabled) {
        val speed by preferences.einkRippleSpeed.collectAsState()
        EinkChoice(
            title = stringResource(R.string.eink_ripple_speed),
            value = speed,
            entries = mapOf(
                RippleSpeed.SLOW to stringResource(R.string.eink_ripple_slow),
                RippleSpeed.STANDARD to stringResource(R.string.eink_ripple_standard),
                RippleSpeed.FAST to stringResource(R.string.eink_ripple_fast),
            ),
            inReader = inReader,
            onValueChange = preferences.einkRippleSpeed::set,
        )
    }
}

@Composable
private fun EinkGrayLevelsPreference(preferences: UiPreferences, colorEink: Boolean, inReader: Boolean) {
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
    EinkChoice(
        value = selectedLevel,
        title = stringResource(R.string.settings_eink_gray_levels),
        entries = entries,
        inReader = inReader,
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

@Composable
private fun EinkGrayCurvePreference(preferences: UiPreferences, inReader: Boolean) {
    val curve by preferences.einkGrayCurve.collectAsState()
    EinkChoice(
        title = stringResource(R.string.reader_eink_gray_curve),
        value = curve,
        entries = mapOf(
            EinkGray.Curve.SOFT to stringResource(R.string.reader_eink_curve_soft),
            EinkGray.Curve.CONTRAST to stringResource(R.string.reader_eink_curve_contrast),
            EinkGray.Curve.SHADOW_LIFT to stringResource(R.string.reader_eink_curve_shadow_lift),
            EinkGray.Curve.PRINT to stringResource(R.string.reader_eink_curve_print),
            EinkGray.Curve.NONE to stringResource(R.string.reader_eink_curve_none),
        ),
        inReader = inReader,
        onValueChange = preferences.einkGrayCurve::set,
    )
}

@Composable
private fun EinkToggle(title: String, subtitle: String, preference: Preference<Boolean>, inReader: Boolean) {
    if (inReader) {
        CheckboxItem(label = title, pref = preference)
    } else {
        val checked by preference.collectAsState()
        SwitchPreferenceWidget(
            title = title,
            subtitle = subtitle,
            checked = checked,
            onCheckedChanged = preference::set,
        )
    }
}

@Composable
private fun <T> EinkChoice(
    title: String,
    value: T,
    entries: Map<T, String>,
    inReader: Boolean,
    onValueChange: (T) -> Unit,
) {
    if (inReader) {
        HeadingItem(title)
        SettingsChipRow(modifier = Modifier.selectableGroup()) {
            for ((option, label) in entries) {
                FilterChip(
                    modifier = Modifier.heightIn(min = 48.dp),
                    selected = value == option,
                    onClick = { onValueChange(option) },
                    label = { Text(label) },
                )
            }
        }
    } else {
        ListPreferenceWidget(
            value = value,
            title = title,
            subtitle = entries.getValue(value),
            icon = null,
            entries = entries,
            onValueChange = onValueChange,
        )
    }
}
