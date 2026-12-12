package eu.kanade.presentation.reader.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.SliderDefaults
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import eu.kanade.presentation.components.AdaptiveSheet
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.reader.hudBandHeight
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.ui.reader.setting.grayRgb
import eu.kanade.tachiyomi.ui.reader.setting.grayTone
import eu.kanade.presentation.reader.HudBand
import eu.kanade.presentation.reader.hudColor
import eu.kanade.tachiyomi.ui.reader.setting.HUD_FONT_SIZES
import eu.kanade.tachiyomi.ui.reader.setting.HudBandStyle
import eu.kanade.tachiyomi.ui.reader.setting.hudHex
import eu.kanade.tachiyomi.ui.reader.setting.parseHudColor
import kotlin.math.roundToInt
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

private val fields = mapOf(
    HudField.CLOCK to R.string.reader_hud_clock,
    HudField.BATTERY to R.string.reader_hud_battery,
    HudField.WIFI_BATTERY to R.string.reader_hud_wifi_battery,
    HudField.PAGE to R.string.reader_hud_page,
    HudField.PERCENT to R.string.reader_hud_percent,
    HudField.SERIES to R.string.reader_hud_series,
    HudField.BOOK to R.string.reader_hud_book,
)

private val slots = mapOf(
    HudSlot.TOP_LEFT to R.string.reader_hud_top_left,
    HudSlot.TOP_CENTER to R.string.reader_hud_top_center,
    HudSlot.TOP_RIGHT to R.string.reader_hud_top_right,
    HudSlot.BOTTOM_LEFT to R.string.reader_hud_bottom_left,
    HudSlot.BOTTOM_CENTER to R.string.reader_hud_bottom_center,
    HudSlot.BOTTOM_RIGHT to R.string.reader_hud_bottom_right,
)

@Composable
internal fun ReaderHudEditorButton(preferences: ReaderPreferences, eink: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.reader_hud_title)
    val description = stringResource(R.string.reader_hud_open)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(9.dp))
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = description, role = Role.Button) { open = true }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_reader_header_footer), contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.reader_hud_hint), style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
    if (open) ReaderHudEditor(preferences, eink) { open = false }
}

@Composable
internal fun ReaderHudEditor(preferences: ReaderPreferences, eink: Boolean, onDismissRequest: () -> Unit) {
    val ui = remember { Injekt.get<UiPreferences>() }
    val colorDisplay by ui.einkColorDisplay.collectAsState()
    val deviceMono = eink && !colorDisplay
    var chosenMode by rememberSaveable(eink) { mutableStateOf(eink) }
    val mode = deviceMono || chosenMode
    val mono = mode && !colorDisplay
    val height = if (LocalConfiguration.current.screenHeightDp < 600) .96f else .85f
    AdaptiveSheet(
        onDismissRequest = onDismissRequest,
        modifier = Modifier.fillMaxHeight(height),
        enableSwipeDismiss = false,
        border = readerSheetBorder(eink),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window, eink) {
            window?.setDimAmount(if (eink) 0f else 0.5f)
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_reader_header_footer), contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.reader_hud_title),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                TextButton(onClick = onDismissRequest) { Text(stringResource(R.string.reader_hud_done)) }
            }
            key(mode, mono) {
                val pref = remember(preferences) { preferences.hud(mode, mono) }
                val layout by pref.collectAsState()
                var appearance by rememberSaveable { mutableStateOf(false) }
                var slot by rememberSaveable { mutableStateOf(HudSlot.BOTTOM_CENTER) }
                var field by rememberSaveable {
                    mutableStateOf(layout.items.firstOrNull { it.slot == slot && it.visible }?.field ?: HudField.PAGE)
                }
                // Old layouts may contain hidden items. Treat them as empty slots in the editor;
                // selecting their chip restores them with their saved appearance.
                val item = layout.item(slot, field)?.takeIf { it.visible }
                var styleRow by rememberSaveable { mutableStateOf(slot.ordinal / 3) }
                var reset by rememberSaveable { mutableStateOf(false) }
                var undo by remember(pref) { mutableStateOf<HudVisibilityEdit?>(null) }
                LaunchedEffect(layout) {
                    if (undo?.after != layout) undo = null
                }
                fun hide(clearAll: Boolean) {
                    val edit = HudVisibilityEdit(pref.get(), slot, field, clearAll)
                    pref.set(edit.after)
                    undo = edit
                    field = edit.after.items.firstOrNull { it.slot == slot && it.visible }?.field ?: HudField.PAGE
                }
                PrimaryTabRow(selectedTabIndex = if (appearance) 1 else 0) {
                    for ((index, label) in listOf(R.string.reader_hud_items_tab, R.string.reader_hud_style_tab).withIndex()) {
                        Tab(
                            selected = appearance == (index == 1),
                            onClick = { appearance = index == 1 },
                            text = { Text(stringResource(label)) },
                        )
                    }
                }
                val contentScroll = rememberScrollState()
                val styleScroll = rememberScrollState()
                Column(
                    Modifier.fillMaxWidth().weight(1f).verticalScroll(if (appearance) styleScroll else contentScroll),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (!deviceMono) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (profile in listOf(false, true)) {
                                ReaderOption(
                                    selected = mode == profile, onClick = { chosenMode = profile },
                                    label = { Text(stringResource(if (profile) R.string.reader_hud_eink else R.string.reader_hud_standard)) },
                                )
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.reader_settings_sample),
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    HudPreview(layout)
                    if (!appearance) {
                        SectionTitle(stringResource(R.string.reader_hud_position))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            for (row in 0..1) {
                                val rowLabel = if (row == 0) R.string.reader_hud_header else R.string.reader_hud_footer
                                Row(
                                    Modifier.fillMaxWidth().selectableGroup(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        stringResource(rowLabel),
                                        modifier = Modifier.weight(.95f),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                    for ((col, label) in listOf(R.string.reader_hud_left, R.string.reader_hud_center, R.string.reader_hud_right).withIndex()) {
                                        val target = HudSlot.entries[row * 3 + col]
                                        val fullName = stringResource(slots.getValue(target))
                                        val members = layout.items.filter { it.slot == target && it.visible }
                                        val empty = stringResource(R.string.reader_hud_empty)
                                        val details = members.map { stringResource(fields.getValue(it.field)) }
                                            .joinToString(" · ").ifEmpty { empty }
                                        val summary = when (members.singleOrNull()?.field) {
                                            HudField.PAGE -> stringResource(R.string.reader_hud_page_short)
                                            HudField.WIFI_BATTERY -> stringResource(R.string.reader_hud_wifi_short)
                                            else -> details
                                        }
                                        HudChoice(stringResource(label), target == slot, Modifier.weight(1f), "$fullName · $details", summary) {
                                            slot = target
                                            field = layout.items.firstOrNull { it.slot == target && it.visible }?.field ?: HudField.PAGE
                                            styleRow = row
                                        }
                                    }
                                }
                            }
                        }
                        HorizontalDivider()
                        val siblings = layout.items.filter { it.visible && it.slot == slot }
                        val slotName = stringResource(slots.getValue(slot))
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                stringResource(R.string.reader_hud_slot_contents, slotName),
                                Modifier.align(Alignment.CenterVertically).semantics { heading() },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            // With one field, hiding that field already clears the position.
                            if (siblings.size > 1) {
                                TextButton(onClick = { hide(clearAll = true) }) {
                                    Text(stringResource(R.string.reader_settings_clear, slotName))
                                }
                            }
                        }
                        FlowRow(
                            Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((choice, title) in fields) {
                                val present = layout.item(slot, choice)?.visible == true
                                val name = stringResource(title)
                                val replacing = !present && choice.showsBattery && siblings.any { it.field.showsBattery }
                                val description = when {
                                    present -> name
                                    replacing -> stringResource(R.string.reader_hud_replace, name)
                                    else -> stringResource(R.string.reader_hud_add_field, name)
                                }
                                HudChoice(
                                    name,
                                    choice == field && present,
                                    Modifier,
                                    description,
                                    fill = false,
                                    leadingIcon = when {
                                        present -> null
                                        replacing -> ({ Icon(painterResource(R.drawable.ic_hud_swap), null) })
                                        else -> ({ Icon(Icons.Default.Add, null, Modifier.size(16.dp)) })
                                    },
                                ) {
                                    field = choice
                                    if (!present) pref.set(pref.get().showField(choice, slot))
                                }
                            }
                        }
                        undo?.takeIf { it.slot == slot && it.after == layout }?.let { edit ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                val status = if (edit.clearAll) {
                                    stringResource(R.string.reader_settings_cleared, slotName)
                                } else {
                                    stringResource(R.string.reader_settings_hidden, slotName, stringResource(fields.getValue(edit.field)))
                                }
                                Text(status, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                TextButton(onClick = {
                                    edit.undo(pref.get())?.let { restored ->
                                        pref.set(restored)
                                        field = edit.field
                                    }
                                    undo = null
                                }) { Text(stringResource(R.string.reader_settings_undo)) }
                            }
                        }
                        val currentItem = item
                        if (currentItem != null) {
                            HorizontalDivider()
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                val name = stringResource(fields.getValue(field))
                                Text(name, Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { hide(clearAll = false) }) {
                                    val label = if (field == HudField.PAGE) stringResource(R.string.reader_hud_page_short) else name
                                    Text(stringResource(R.string.reader_settings_hide, label))
                                }
                            }
                            if (siblings.size > 1) {
                                val index = siblings.indexOf(currentItem)
                                val order = siblings.map { stringResource(fields.getValue(it.field)) }.joinToString(" · ")
                                Text(stringResource(R.string.reader_hud_order, order))
                                Row {
                                    TextButton(enabled = index > 0, onClick = { pref.set(layout.move(currentItem, -1)) }) {
                                        Text(stringResource(R.string.reader_hud_earlier))
                                    }
                                    TextButton(enabled = index < siblings.lastIndex, onClick = { pref.set(layout.move(currentItem, 1)) }) {
                                        Text(stringResource(R.string.reader_hud_later))
                                    }
                                }
                            }
                            HudNumber(R.string.reader_hud_size, currentItem.size, HUD_FONT_SIZES, "sp", { pref.get().item(slot, field)?.size ?: currentItem.size }) { size ->
                                val current = pref.get()
                                current.item(slot, field)?.let { pref.set(current.update(it.copy(size = size))) }
                            }
                            HudColorPicker(
                                if (mono) R.string.reader_gray_text else R.string.reader_hud_text_color,
                                currentItem.color, allowNoBackground = false, monochrome = mono,
                            ) { color -> if (color != null) pref.set(layout.update(currentItem.copy(color = color))) }
                        }
                    } else {
                        SectionTitle(stringResource(R.string.reader_hud_page_layout))
                        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (reserve in listOf(true, false)) {
                                val label = if (reserve) R.string.reader_hud_reserve else R.string.reader_hud_overlay
                                HudChoice(stringResource(label), layout.reserve == reserve, Modifier.weight(1f)) {
                                    pref.set(layout.copy(reserve = reserve))
                                }
                            }
                        }
                        SectionTitle(stringResource(R.string.reader_hud_style_tab))
                        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for ((i, label) in listOf(R.string.reader_hud_header, R.string.reader_hud_footer).withIndex()) {
                                HudChoice(stringResource(label), styleRow == i, Modifier.weight(1f)) { styleRow = i }
                            }
                        }
                        val band = layout.band(styleRow)
                        @Composable
                        fun margin(label: Int, read: (HudBandStyle) -> Int, update: HudBandStyle.(Int) -> HudBandStyle) {
                            HudNumber(label, read(band), 0..HudBandStyle.MAX_PADDING, "dp", { read(pref.get().band(styleRow)) }, showSlider = true) { value ->
                                val current = pref.get()
                                pref.set(current.withBand(styleRow, current.band(styleRow).update(value)))
                            }
                        }
                        margin(R.string.reader_hud_top_padding, { it.top }) { copy(top = it) }
                        margin(R.string.reader_hud_bottom_padding, { it.bottom }) { copy(bottom = it) }
                        margin(R.string.reader_hud_left_padding, { it.left }) { copy(left = it) }
                        margin(R.string.reader_hud_right_padding, { it.right }) { copy(right = it) }
                        HudColorPicker(
                            if (mono) R.string.reader_gray_background else R.string.reader_hud_background,
                            band.background, allowNoBackground = true, monochrome = mono,
                        ) { pref.set(layout.withBand(styleRow, band.copy(background = it))) }
                        if (mode) {
                            val liveUpdates by preferences.readerHudLiveUpdatesOnEink.collectAsState()
                            HorizontalDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable(role = Role.Switch) {
                                        preferences.readerHudLiveUpdatesOnEink.set(!liveUpdates)
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.reader_hud_live_updates_eink),
                                        style = MaterialTheme.typography.bodyLarge,
                                    )
                                    Text(
                                        text = stringResource(R.string.reader_hud_live_updates_eink_summary),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = liveUpdates,
                                    onCheckedChange = null,
                                )
                            }
                        }
                        HorizontalDivider()
                        TextButton(onClick = { reset = true }) { Text(stringResource(R.string.reader_hud_reset)) }
                    }
                }
                if (reset) {
                    AlertDialog(
                        onDismissRequest = { reset = false },
                        title = { Text(stringResource(R.string.reader_hud_reset_profile)) },
                        dismissButton = { TextButton(onClick = { reset = false }) { Text(stringResource(R.string.reader_hud_cancel)) } },
                        confirmButton = { TextButton(onClick = {
                            pref.set(ReaderHudLayout.defaults(mode))
                            reset = false
                        }) { Text(stringResource(R.string.reader_hud_reset)) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, Modifier.padding(top = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun HudChoice(
    label: String,
    chosen: Boolean,
    modifier: Modifier,
    description: String = label,
    summary: String? = null,
    fill: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    ReaderOption(
        selected = chosen,
        modifier = modifier.semantics { contentDescription = description },
        fill = fill,
        onClick = onClick,
        label = {
            Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    leadingIcon?.invoke()
                    Text(label, textAlign = TextAlign.Center)
                }
                if (summary != null) Text(
                    summary, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }
        },
    )
}

@Composable
private fun HudMenu(title: String, modifier: Modifier = Modifier, choices: @Composable ColumnScope.(() -> Unit) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(7.dp), modifier = modifier) { Text(title) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices { open = false }
        }
    }
}

@Composable
private fun HudNumber(label: Int, value: Int, range: IntRange, unit: String, latest: () -> Int, showSlider: Boolean = false, change: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(label)
    var sliderValue by remember { mutableStateOf<Float?>(null) }
    val displayed = sliderValue?.roundToInt() ?: value
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val stack = maxWidth < (if (showSlider) 420.dp else 336.dp) || density.fontScale > 1.25f
        Column {
            if (stack) Text(title)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.End) {
                if (!stack) Text(title, Modifier.weight(1f))
                for (offset in -1..1) {
                    if (showSlider && offset == 0) {
                        Slider(
                            value = sliderValue ?: value.toFloat(),
                            onValueChange = { sliderValue = it },
                            onValueChangeFinished = {
                                sliderValue?.roundToInt()?.let(change)
                                sliderValue = null
                            },
                            valueRange = range.first.toFloat()..range.last.toFloat(),
                            steps = range.last - range.first - 1,
                            thumb = {
                                Box(Modifier.size(12.dp, 24.dp).background(MaterialTheme.colorScheme.onSurface, RoundedCornerShape(4.dp)))
                            },
                            track = { slider ->
                                SliderDefaults.Track(sliderState = slider, modifier = Modifier.height(4.dp))
                            },
                            modifier = Modifier.weight(1.5f).semantics { contentDescription = title },
                        )
                    }
                    val description = when (offset) {
                        -1 -> stringResource(R.string.reader_hud_decrease, title)
                        1 -> stringResource(R.string.reader_hud_increase, title)
                        else -> "$title · $displayed $unit"
                    }
                    TextButton(
                        enabled = offset == 0 || value + offset in range,
                        onClick = { if (offset == 0) editing = true else change((latest() + offset).coerceIn(range)) },
                        modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
                            .semantics { contentDescription = description },
                    ) {
                        Text(when (offset) {
                            -1 -> "−"
                            1 -> "+"
                            else -> "$displayed $unit"
                        })
                    }
                }
            }
        }
    }
    if (editing) {
        var input by rememberSaveable { mutableStateOf(value.toString()) }
        val parsed = input.toIntOrNull()?.takeIf { it in range }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(title) },
            text = {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("${range.first}–${range.last} $unit") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    isError = parsed == null,
                )
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(R.string.reader_hud_cancel)) }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    if (parsed != null) change(parsed)
                    editing = false
                }) { Text(stringResource(R.string.reader_hud_apply)) }
            },
        )
    }
}

@Composable
private fun HudColorPicker(label: Int, value: Int?, allowNoBackground: Boolean, monochrome: Boolean, change: (Int?) -> Unit) {
    if (monochrome) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(label), Modifier.weight(1f))
            val toneLabel = value?.let { stringResource(R.string.reader_hud_gray_level, grayTone(it)) }
                ?: stringResource(R.string.reader_hud_no_background)
            HudMenu(toneLabel) { close ->
                val tones = listOf(0, 64, 128, 192, 255)
                val labels = listOf(
                    R.string.reader_gray_black, R.string.reader_gray_dark, R.string.reader_gray_middle,
                    R.string.reader_gray_light, R.string.reader_gray_white,
                )
                if (allowNoBackground) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.reader_hud_no_background)) },
                        onClick = { change(null); close() },
                    )
                }
                for ((idx, tone) in tones.withIndex()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(labels[idx])) },
                        leadingIcon = { Box(Modifier.size(22.dp).background(hudColor(grayRgb(tone))).border(1.dp, Color.Gray)) },
                        onClick = { change(grayRgb(tone)); close() },
                    )
                }
            }
        }
        return
    }
    var open by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f))
        OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(7.dp)) {
            if (value != null) {
                Box(Modifier.size(22.dp).background(hudColor(value)).border(1.dp, MaterialTheme.colorScheme.outline))
                Spacer(Modifier.size(6.dp))
            }
            Text(value?.let { "#${hudHex(it)}" } ?: stringResource(R.string.reader_hud_no_background))
        }
    }
    if (!open) return
    var hex by rememberSaveable { mutableStateOf(hudHex(value ?: 0)) }
    var lastValid by rememberSaveable { mutableStateOf(value ?: 0) }
    fun edit(rgb: Int) {
        lastValid = rgb
        hex = hudHex(rgb)
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow {
                    for (rgb in listOf(0x000000, 0x555555, 0xFFFFFF, 0x8C3028, 0x204D76, 0x26543C)) {
                        val swatch = "#${hudHex(rgb)}"
                        Box(
                            Modifier.size(48.dp).clickable(role = Role.Button) { edit(rgb) }
                                .semantics { contentDescription = swatch; selected = parseHudColor(hex) == rgb },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(Modifier.size(32.dp).background(hudColor(rgb)).border(1.dp, MaterialTheme.colorScheme.outline))
                        }
                    }
                }
                OutlinedTextField(
                    value = hex,
                    onValueChange = {
                        hex = it
                        parseHudColor(it)?.let { valid -> lastValid = valid }
                    },
                    label = { Text(stringResource(R.string.reader_hud_hex_color)) },
                    singleLine = true,
                    isError = parseHudColor(hex) == null,
                    supportingText = { if (parseHudColor(hex) == null) Text(stringResource(R.string.reader_hud_color_error)) },
                )
                val channelNames = listOf(R.string.reader_hud_red, R.string.reader_hud_green, R.string.reader_hud_blue)
                for ((idx, shift) in listOf(16, 8, 0).withIndex()) {
                    val component = (lastValid shr shift) and 255
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${stringResource(channelNames[idx])} $component", Modifier.widthIn(min = 54.dp))
                        Slider(value = component.toFloat(), valueRange = 0f..255f, onValueChange = {
                            edit((lastValid and (255 shl shift).inv()) or (it.roundToInt() shl shift))
                        })
                    }
                }
                if (allowNoBackground) {
                    TextButton(onClick = { change(null); open = false }) { Text(stringResource(R.string.reader_hud_no_background)) }
                }
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.reader_hud_cancel)) } },
        confirmButton = {
            TextButton(enabled = parseHudColor(hex) != null, onClick = { change(parseHudColor(hex)); open = false }) {
                Text(stringResource(R.string.reader_hud_apply))
            }
        },
    )
}

@Composable
private fun HudPreview(layout: ReaderHudLayout) {
    val values = mapOf(
        HudField.CLOCK to "12:34", HudField.PAGE to "12/48",
        HudField.BATTERY to "86%", HudField.WIFI_BATTERY to "86%", HudField.PERCENT to "25%",
        HudField.SERIES to stringResource(R.string.reader_hud_preview_series),
        HudField.BOOK to stringResource(R.string.reader_hud_preview_book),
    )
    val top = hudBandHeight(layout, 0)
    val bottom = hudBandHeight(layout, 1)
    val previewTitle = stringResource(R.string.reader_hud_preview)
    Box(Modifier.fillMaxWidth().height(44.dp + top + bottom).background(Color.White).border(1.dp, Color.Gray)
        .padding(1.dp).clearAndSetSemantics { contentDescription = previewTitle }) {
        Canvas(Modifier.fillMaxSize().padding(
            top = if (layout.reserve) top else 0.dp,
            bottom = if (layout.reserve) bottom else 0.dp,
        )) {
            val w = size.width
            val h = size.height
            val stroke = 1.dp.toPx()
            drawRect(Color.Gray, Offset(w * .02f, h * .08f), Size(w * .55f, h * .84f), style = Stroke(stroke))
            drawRect(Color.Gray, Offset(w * .59f, h * .08f), Size(w * .39f, h * .84f), style = Stroke(stroke))
            // A quiet panel and a motion panel show how text behaves over light and busy artwork.
            drawCircle(Color.Gray, h * .13f, Offset(w * .41f, h * .34f))
            val hills = androidx.compose.ui.graphics.Path().apply {
                moveTo(w * .02f, h * .92f)
                lineTo(w * .17f, h * .28f)
                lineTo(w * .31f, h * .80f)
                lineTo(w * .37f, h * .60f)
                lineTo(w * .49f, h * .92f)
                close()
            }
            drawPath(hills, Color.LightGray)
            for (i in 0..6) {
                val y = h * (.20f + i * .10f)
                drawLine(Color.Gray, Offset(w * (.62f + (i % 3) * .06f), y), Offset(w * .98f, y), stroke)
            }
        }
        if (top > 0.dp) HudBand(layout, 0, { values[it].orEmpty() }, Modifier.align(Alignment.TopCenter).height(top))
        if (bottom > 0.dp) HudBand(layout, 1, { values[it].orEmpty() }, Modifier.align(Alignment.BottomCenter).height(bottom))
    }
}
