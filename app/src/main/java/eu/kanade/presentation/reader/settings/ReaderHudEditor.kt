package eu.kanade.presentation.reader.settings

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.presentation.reader.HudBand
import eu.kanade.presentation.reader.HudPreviewStatus
import eu.kanade.presentation.reader.HudReading
import eu.kanade.presentation.reader.collectHudLayout
import eu.kanade.presentation.reader.fitHudBands
import eu.kanade.presentation.reader.hudBandHeight
import eu.kanade.presentation.reader.hudColor
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.setting.HUD_FONT_SIZES
import eu.kanade.tachiyomi.ui.reader.setting.HudBandStyle
import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.grayRgb
import eu.kanade.tachiyomi.ui.reader.setting.grayTone
import eu.kanade.tachiyomi.ui.reader.setting.hudHex
import eu.kanade.tachiyomi.ui.reader.setting.parseHudColor
import tachiyomi.core.common.preference.toggle
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource as composeStringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.math.roundToInt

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
internal fun ReaderHudEditorButton(preferences: ReaderPreferences, eink: Boolean, reading: HudReading? = null) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.reader_hud_title)
    val description = stringResource(R.string.reader_hud_open)
    val colorDisplay by remember { Injekt.get<UiPreferences>() }.einkColorDisplay.collectAsState()
    val layout by remember(preferences, eink, colorDisplay) { preferences.hud(eink, !colorDisplay) }.collectHudLayout()
    val pageSlots = slots.filterKeys { layout.item(it, HudField.PAGE)?.visible == true }
    val positions = if (pageSlots.isEmpty()) {
        stringResource(R.string.reader_hud_hidden)
    } else {
        pageSlots.values.map { stringResource(it) }.joinToString(" / ")
    }
    val placement = stringResource(if (layout.reserve) R.string.reader_hud_reserve else R.string.reader_hud_overlay)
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
            Text(stringResource(R.string.reader_hud_hint, positions, placement), style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
    if (open) ReaderHudEditor(preferences, eink, reading) { open = false }
}

@Composable
internal fun ReaderHudEditor(
    preferences: ReaderPreferences,
    eink: Boolean,
    reading: HudReading?,
    onDismissRequest: () -> Unit,
) {
    val ui = remember { Injekt.get<UiPreferences>() }
    val colorDisplay by ui.einkColorDisplay.collectAsState()
    val deviceMono = eink && !colorDisplay
    var chosenMode by rememberSaveable(eink) { mutableStateOf(eink) }
    val mode = deviceMono || chosenMode
    val mono = mode && !colorDisplay
    var appearance by rememberSaveable { mutableStateOf(false) }
    var previewOpen by rememberSaveable { mutableStateOf(false) }
    var fullPreview by rememberSaveable { mutableStateOf(false) }
    // Keep the editing session above the dialog and its compact/expanded content.
    val pref = remember(preferences, mode, mono) { preferences.hud(mode, mono) }
    val profile = pref.key()
    val layout by pref.collectHudLayout()
    val previewStatus = reading?.state?.preview(layout) ?: HudPreviewStatus.Sample
    var selectedSlot by rememberSaveable(profile) { mutableStateOf(layout.initialHudSlot()) }
    var selectedField by rememberSaveable(profile) { mutableStateOf(layout.initialHudField(selectedSlot)) }
    var selectedRow by rememberSaveable(profile) { mutableIntStateOf(selectedSlot.ordinal / 3) }
    var resetProfile by rememberSaveable(profile) { mutableStateOf<String?>(null) }
    val undoSaver = remember(pref) {
        listSaver<HudVisibilityEdit?, String>(
            save = { it?.takeIf { edit -> edit.after == pref.get() }?.save(profile).orEmpty() },
            restore = { HudVisibilityEdit.restore(it, profile, pref.get()) },
        )
    }
    var undo by rememberSaveable(profile, stateSaver = undoSaver) { mutableStateOf<HudVisibilityEdit?>(null) }
    LaunchedEffect(pref, layout) {
        // Two quick edits can get ahead of the collected preference. An older
        // emission must never discard the undo for the most recent button.
        val current = pref.get()
        if (undo?.after != current) undo = null
        if (current.item(selectedSlot, selectedField)?.visible != true) {
            selectedField = current.initialHudField(selectedSlot)
        }
    }
    val closeEditor = {
        undo = null
        onDismissRequest()
    }
    AdaptiveSheet(
        onDismissRequest = closeEditor,
        modifier = Modifier.fillMaxHeight(.95f),
        enableSwipeDismiss = false,
        border = readerSheetBorder(eink),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window, eink) {
            window?.setDimAmount(if (eink) 0f else 0.5f)
        }
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp)) {
            val sheetHeight = maxHeight
            val compact = sheetHeight < 400.dp
            val previewOnly = compact && previewOpen
            val fontScale = LocalDensity.current.fontScale
            // Reserve the same 48dp for the title and Undo so tabs never move under a tap.
            // At 1.3x allow another 68dp for Done and 100dp per English tab.
            val roomForTabs = maxWidth >= 416.dp && fontScale <= 1.3f
            val inlineTabs = compact && deviceMono && roomForTabs
            val iconTitle = inlineTabs || (compact && !deviceMono && !roomForTabs)
            val selectedTab = if (previewOnly) 2 else if (appearance) 1 else 0
            val slot = selectedSlot
            val pending = undo?.takeIf { (it.destination ?: it.slot) == slot && it.after == layout }
            val undoStatus = pending?.let { edit ->
                val slotName = stringResource(slots.getValue(slot))
                val name = stringResource(fields.getValue(edit.field))
                when {
                    edit.clearAll -> stringResource(R.string.reader_settings_cleared, slotName)
                    edit.destination != null -> stringResource(R.string.reader_hud_moved, name, slotName)
                    else -> stringResource(R.string.reader_settings_hidden, slotName, name)
                }
            }.orEmpty()
            fun selectPosition(target: HudSlot, targetField: HudField = layout.initialHudField(target)) {
                selectedSlot = target
                selectedField = targetField
                selectedRow = target.ordinal / 3
            }
            fun undoVisibility(edit: HudVisibilityEdit) {
                if (undo !== edit || selectedSlot != slot) return
                undo = null
                edit.undo(pref.get())?.let { restored ->
                    pref.set(restored)
                    selectPosition(edit.slot, edit.field)
                }
            }
            @Composable
            fun editorTabs(modifier: Modifier = Modifier) {
                val tabs = if (compact) {
                    listOf(R.string.reader_hud_items_short, R.string.reader_hud_style_short, R.string.reader_hud_preview_short)
                } else {
                    listOf(R.string.reader_hud_items_tab, R.string.reader_hud_style_tab)
                }
                PrimaryTabRow(selectedTabIndex = selectedTab, modifier = modifier) {
                    for ((index, label) in tabs.withIndex()) {
                        Tab(
                            selected = selectedTab == index,
                            onClick = {
                                previewOpen = index == 2
                                if (index != 2) appearance = index == 1
                            },
                            text = { Text(stringResource(label)) },
                        )
                    }
                }
            }
            Column(Modifier.fillMaxSize()) {
                val title = stringResource(R.string.reader_hud_title)
                // Keep the pinned actions above partially scrolled controls in the accessibility tree.
                Row(
                    Modifier.fillMaxWidth().zIndex(1f).semantics {
                        isTraversalGroup = true
                        if (iconTitle) paneTitle = title
                    },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (inlineTabs && pending != null) {
                        val undoLabel = composeStringResource(MR.strings.action_undo)
                        IconButton(
                            onClick = { undoVisibility(pending) },
                            modifier = Modifier.size(48.dp).semantics {
                                contentDescription = undoLabel
                                stateDescription = undoStatus
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null)
                        }
                    } else {
                        Box(
                            Modifier.width(if (inlineTabs) 48.dp else 32.dp),
                            contentAlignment = if (inlineTabs) Alignment.Center else Alignment.CenterStart,
                        ) {
                            Icon(painterResource(R.drawable.ic_reader_header_footer), contentDescription = null)
                        }
                    }
                    when {
                        inlineTabs -> editorTabs(Modifier.weight(1f))
                        iconTitle -> Spacer(Modifier.weight(1f))
                        else -> Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    }
                    if (compact && !deviceMono) {
                        // Keep the edited profile visible when the preview is a separate tab.
                        HudMenu(stringResource(if (mode) R.string.reader_hud_eink else R.string.reader_hud_standard)) { close ->
                            for (profile in listOf(false, true)) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(if (profile) R.string.reader_hud_eink else R.string.reader_hud_standard)) },
                                    enabled = profile != mode,
                                    onClick = { chosenMode = profile; close() },
                                )
                            }
                        }
                    }
                    TextButton(onClick = closeEditor) { Text(stringResource(R.string.reader_hud_done)) }
                }
                if (!inlineTabs) editorTabs(Modifier.zIndex(1f))
                key(mode, mono) {
                    // Bind actions to the controls actually drawn. Hiding the page can select
                    // the clock before the next frame, while its old Hide button is still live.
                    val field = selectedField
                    val styleRow = selectedRow
                    fun editLayout(change: ReaderHudLayout.() -> ReaderHudLayout) {
                        val before = pref.get()
                        val after = before.change()
                        if (after == before) return
                        undo = null
                        pref.set(after)
                    }
                    fun editItem(edit: ReaderHudLayout.(HudItem) -> ReaderHudLayout) {
                        if (slot != selectedSlot || field != selectedField) return
                        editLayout { editVisibleItem(slot, field, edit) }
                    }
                    fun editVisibility(clearAll: Boolean = false, destination: HudSlot? = null) {
                        if (slot != selectedSlot || field != selectedField) return
                        val before = pref.get()
                        val edit = HudVisibilityEdit(before, slot, field, clearAll, destination)
                        if (edit.after == before) return
                        pref.set(edit.after)
                        undo = edit
                        if (destination != null) selectPosition(destination, edit.field)
                        else selectedField = edit.after.initialHudField(slot)
                    }
                    val contentScroll = rememberScrollState()
                    val styleScroll = rememberScrollState()
                    val previewScroll = rememberScrollState()
                    // Keep the result visible while adjusting the controls. On short screens leave the
                    // available space to the scrollable form, with only the tabs and Done pinned.
                    val previewLayout = fitHudBands(layout)
                    val bandHeight = hudBandHeight(previewLayout, 0) + hudBandHeight(previewLayout, 1)
                    val pinPreview = sheetHeight >= 400.dp + bandHeight && fontScale <= 1.5f
                    @Composable
                    fun preview() {
                        if (!compact && !deviceMono) {
                            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (profile in listOf(false, true)) {
                                    ReaderOption(
                                        selected = mode == profile, onClick = { chosenMode = profile },
                                        label = { Text(stringResource(if (profile) R.string.reader_hud_eink else R.string.reader_hud_standard)) },
                                    )
                                }
                            }
                        }
                        Column(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { fullPreview = true },
                        ) {
                            // Keep the action above even a tall header on a short landscape screen.
                            FlowRow(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.reader_hud_full_preview),
                                    style = MaterialTheme.typography.labelMedium,
                                    textDecoration = TextDecoration.Underline,
                                )
                                val description = when {
                                    reading == null -> R.string.reader_settings_sample
                                    previewStatus.usesSamples -> R.string.reader_hud_partial_preview
                                    else -> R.string.reader_hud_current_preview
                                }
                                Text(stringResource(description), style = MaterialTheme.typography.labelMedium)
                            }
                            HudPreview(
                                previewLayout,
                                reading,
                                previewStatus,
                                Modifier.fillMaxWidth().height(32.dp + bandHeight).background(Color.White).border(1.dp, Color.Gray)
                                    .padding(1.dp).clearAndSetSemantics {},
                            )
                        }
                    }
                    if (pinPreview) preview()
                    val scroll = if (previewOnly) previewScroll else if (appearance) styleScroll else contentScroll
                    Column(
                        Modifier.fillMaxWidth().weight(1f).clipToBounds().verticalScroll(scroll)
                            .padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!compact && !pinPreview) preview()
                        if (previewOnly) {
                            preview()
                        } else if (!appearance) {
                            HudSlotGrid(layout, slot) { selectPosition(it) }
                            HorizontalDivider()
                            val siblings = layout.items.filter { it.visible && it.slot == slot }
                            val slotName = stringResource(slots.getValue(slot))
                            // Adding a hidden item again restores its saved style.
                            val currentItem = layout.item(slot, field)?.takeIf { it.visible }
                            if (currentItem != null) {
                                val name = stringResource(shortName(field))
                                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        stringResource(R.string.reader_hud_selected_item, slotName, name),
                                        Modifier.align(Alignment.CenterVertically).semantics { heading() },
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    HudMoveMenu(layout, currentItem) { editVisibility(destination = it) }
                                    TextButton(onClick = { editVisibility() }) {
                                        Text(stringResource(R.string.reader_settings_hide, name))
                                    }
                                }
                            }
                            if (pending != null) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(undoStatus, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    if (!inlineTabs) {
                                        TextButton(onClick = { undoVisibility(pending) }) {
                                            Text(
                                                if (pending.destination != null) composeStringResource(MR.strings.action_undo)
                                                else stringResource(R.string.reader_settings_undo),
                                            )
                                        }
                                    }
                                }
                            }
                            if (siblings.size > 1 && currentItem != null) {
                                val index = siblings.indexOf(currentItem)
                                FlowRow(
                                    Modifier.fillMaxWidth().selectableGroup(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for (member in siblings) {
                                        HudChoice(
                                            stringResource(fields.getValue(member.field)), member == currentItem,
                                            modifier = Modifier, fill = false,
                                        ) { selectedField = member.field }
                                    }
                                }
                                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton(enabled = index > 0, onClick = { editItem { move(it, -1) } }) {
                                        Text(stringResource(R.string.reader_hud_earlier))
                                    }
                                    TextButton(enabled = index < siblings.lastIndex, onClick = { editItem { move(it, 1) } }) {
                                        Text(stringResource(R.string.reader_hud_later))
                                    }
                                    val clearLabel = stringResource(R.string.reader_settings_clear, slotName)
                                    TextButton(
                                        onClick = { editVisibility(clearAll = true) },
                                        modifier = Modifier.semantics { contentDescription = clearLabel },
                                    ) {
                                        Text(stringResource(R.string.reader_hud_clear))
                                    }
                                }
                            }
                            if (currentItem != null) {
                                HudNumber(R.string.reader_hud_size, currentItem.size, HUD_FONT_SIZES, "sp", { pref.get().item(slot, field)?.size ?: currentItem.size }) { size ->
                                    editItem { update(it.copy(size = size)) }
                                }
                                HudColorPicker(
                                    if (mono) R.string.reader_gray_text else R.string.reader_hud_text_color,
                                    currentItem.color, allowNoBackground = false, monochrome = mono,
                                ) { color -> if (color != null) editItem { update(it.copy(color = color)) } }
                            }
                            val choices = fields.filterKeys { choice -> siblings.none { it.field == choice } }
                            if (choices.isNotEmpty()) {
                                if (currentItem != null) HorizontalDivider()
                                SectionTitle(stringResource(R.string.reader_hud_slot_contents, slotName))
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for ((choice, title) in choices) {
                                        val replacing = choice.showsBattery && siblings.any { it.field.showsBattery }
                                        val name = stringResource(title)
                                        val action = if (replacing) R.string.reader_hud_replace else R.string.reader_hud_add_field
                                        HudChoice(
                                            name, chosen = false, modifier = Modifier,
                                            description = stringResource(action, name), fill = false,
                                            leadingIcon = {
                                                if (replacing) Icon(painterResource(R.drawable.ic_hud_swap), null)
                                                else Icon(Icons.Default.Add, null, Modifier.size(16.dp))
                                            },
                                        ) {
                                            if (slot == selectedSlot) {
                                                selectedField = choice
                                                editLayout { showField(choice, slot) }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            SectionTitle(stringResource(R.string.reader_hud_page_layout))
                            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (reserveSpace in listOf(true, false)) {
                                    val label = if (reserveSpace) R.string.reader_hud_reserve else R.string.reader_hud_overlay
                                    HudChoice(stringResource(label), layout.reserve == reserveSpace, Modifier.weight(1f)) {
                                        editLayout { copy(reserve = reserveSpace) }
                                    }
                                }
                            }
                            if (!compact) SectionTitle(stringResource(R.string.reader_hud_style_tab))
                            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for ((i, label) in listOf(R.string.reader_hud_header, R.string.reader_hud_footer).withIndex()) {
                                    HudChoice(stringResource(label), styleRow == i, Modifier.weight(1f)) {
                                        selectedRow = i
                                    }
                                }
                            }
                            val band = layout.band(styleRow)
                            @Composable
                            fun margin(label: Int, read: (HudBandStyle) -> Int, update: HudBandStyle.(Int) -> HudBandStyle) {
                                HudNumber(label, read(band), 0..HudBandStyle.MAX_PADDING, "dp", { read(pref.get().band(styleRow)) }, showSlider = true) { value ->
                                    editLayout { withBand(styleRow, this.band(styleRow).update(value)) }
                                }
                            }
                            margin(R.string.reader_hud_top_padding, { it.top }) { copy(top = it) }
                            margin(R.string.reader_hud_bottom_padding, { it.bottom }) { copy(bottom = it) }
                            margin(R.string.reader_hud_left_padding, { it.left }) { copy(left = it) }
                            margin(R.string.reader_hud_right_padding, { it.right }) { copy(right = it) }
                            HudColorPicker(
                                if (mono) R.string.reader_gray_background else R.string.reader_hud_background,
                                band.background, allowNoBackground = true, monochrome = mono,
                            ) { color ->
                                editLayout { withBand(styleRow, this.band(styleRow).copy(background = color)) }
                            }
                            if (mode) {
                                val liveUpdates by preferences.readerHudLiveUpdatesOnEink.collectAsState()
                                HorizontalDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 56.dp)
                                        .clickable(role = Role.Switch) {
                                            undo = null
                                            preferences.readerHudLiveUpdatesOnEink.toggle()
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
                            TextButton(onClick = { resetProfile = profile }) { Text(stringResource(R.string.reader_hud_reset)) }
                        }
                    }
                    if (resetProfile == profile) {
                        AlertDialog(
                            onDismissRequest = { resetProfile = null },
                            title = { Text(stringResource(R.string.reader_hud_reset_profile)) },
                            dismissButton = { TextButton(onClick = { resetProfile = null }) { Text(stringResource(R.string.reader_hud_cancel)) } },
                            confirmButton = { TextButton(onClick = {
                                undo = null
                                pref.set(ReaderHudLayout.defaults(mode))
                                selectPosition(HudSlot.BOTTOM_CENTER, HudField.PAGE)
                                resetProfile = null
                            }) { Text(stringResource(R.string.reader_hud_reset)) } },
                        )
                    }
                }
            }
        }
    }
    // Leave the sheet mounted so its selection, scroll and undo survive a preview.
    if (fullPreview) {
        FullHudPreview(layout, reading, previewStatus, preferences) { fullPreview = false }
    }
}

@Composable
private fun HudSlotGrid(layout: ReaderHudLayout, slot: HudSlot, select: (HudSlot) -> Unit) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.reader_hud_position),
                Modifier.weight(.95f).semantics { heading() },
                style = MaterialTheme.typography.labelMedium,
            )
            for (label in listOf(R.string.reader_hud_left, R.string.reader_hud_center, R.string.reader_hud_right)) {
                Text(
                    stringResource(label), Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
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
                for (col in 0..2) {
                    val target = HudSlot.entries[row * 3 + col]
                    val fullName = stringResource(slots.getValue(target))
                    val members = layout.items.filter { it.slot == target && it.visible }
                    val empty = stringResource(R.string.reader_hud_empty)
                    val details = members.map { stringResource(fields.getValue(it.field)) }
                        .joinToString(" · ").ifEmpty { empty }
                    val contents = if (members.size > 1) stringResource(R.string.reader_hud_order, details) else details
                    val first = members.firstOrNull { it.field == HudField.PAGE } ?: members.firstOrNull()
                    val main = first?.let { stringResource(shortName(it.field)) } ?: empty
                    val summary = if (members.size < 2) main else {
                        stringResource(R.string.reader_hud_more_items, main, members.size - 1)
                    }
                    HudChoice(summary, target == slot, Modifier.weight(1f), "$fullName · $contents", compact = true) {
                        select(target)
                    }
                }
            }
        }
    }
}

private fun shortName(field: HudField) = when (field) {
    HudField.PAGE -> R.string.reader_hud_page_short
    HudField.WIFI_BATTERY -> R.string.reader_hud_wifi_short
    else -> fields.getValue(field)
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
    compact: Boolean = false,
    fill: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    ReaderOption(
        selected = chosen,
        modifier = modifier.semantics { contentDescription = description },
        fill = fill,
        role = if (leadingIcon == null) Role.RadioButton else Role.Button,
        onClick = onClick,
        label = {
            Column(Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    leadingIcon?.invoke()
                    if (compact) {
                        Text(
                            label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                        )
                    } else {
                        Text(label, textAlign = TextAlign.Center)
                    }
                }
            }
        },
    )
}

@Composable
private fun HudMoveMenu(layout: ReaderHudLayout, item: HudItem, move: (HudSlot) -> Unit) {
    HudMenu(stringResource(R.string.reader_hud_move_to)) { close ->
        // Match the physical positions and selection in the editor, including in RTL locales.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            for (row in 0..1) {
                Row(
                    Modifier.width(304.dp).padding(horizontal = 6.dp).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (column in 0..2) {
                        val target = HudSlot.entries[row * 3 + column]
                        val current = target == item.slot
                        val enabled = layout.canMoveTo(item, target)
                        val label = stringResource(slots.getValue(target))
                        val caption = if (enabled || current) label else stringResource(R.string.reader_hud_occupied, label)
                        val description = if (current) "$label · ${stringResource(R.string.reader_hud_selected)}" else caption
                        ReaderOption(
                            selected = current,
                            enabled = enabled,
                            fill = true,
                            modifier = Modifier.weight(1f).semantics { contentDescription = description },
                            onClick = {
                                close()
                                move(target)
                            },
                            label = {
                                val colors = MaterialTheme.colorScheme
                                Text(
                                    caption,
                                    modifier = Modifier.clearAndSetSemantics {},
                                    style = MaterialTheme.typography.labelMedium,
                                    textAlign = TextAlign.Center,
                                    color = when {
                                        current -> colors.surface
                                        enabled -> colors.onSurface
                                        else -> colors.onSurface.copy(alpha = .72f)
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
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
    var lastValid by rememberSaveable { mutableIntStateOf(value ?: 0) }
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
private fun FullHudPreview(
    layout: ReaderHudLayout,
    reading: HudReading?,
    status: HudPreviewStatus,
    preferences: ReaderPreferences,
    onClose: () -> Unit,
) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val fullscreen by preferences.fullscreen.collectAsState()
        val drawUnderCutout by preferences.drawUnderCutout.collectAsState()
        // Only change the temporary dialog. The menu and editor keep their system bars.
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window, fullscreen) {
            if (window == null) return@LaunchedEffect
            window.setDimAmount(0f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) controller.hide(WindowInsetsCompat.Type.systemBars())
            else controller.show(WindowInsetsCompat.Type.systemBars())
        }
        val safe = when {
            !fullscreen -> WindowInsets.systemBars.union(WindowInsets.displayCutout)
            !drawUnderCutout -> WindowInsets.displayCutout
            else -> WindowInsets(0)
        }
        val previewTitle = stringResource(R.string.reader_hud_preview)
        HudPreview(
            fitHudBands(layout, safe),
            reading,
            status,
            Modifier.fillMaxSize().semantics { paneTitle = previewTitle }
                .clickable(interactionSource = null, indication = null, role = Role.Button, onClick = onClose)
                .background(Color.White).windowInsetsPadding(safe),
            returnHint = stringResource(R.string.reader_hud_preview_return),
        )
    }
}

@Composable
private fun HudPreview(
    layout: ReaderHudLayout,
    reading: HudReading?,
    status: HudPreviewStatus,
    modifier: Modifier,
    returnHint: String? = null,
) {
    val values = mapOf(
        HudField.CLOCK to status.time, HudField.PAGE to (reading?.pages?.counter ?: "12 / 48"),
        HudField.BATTERY to status.battery, HudField.WIFI_BATTERY to status.battery,
        HudField.PERCENT to (reading?.pages?.percent ?: "25%"),
        HudField.SERIES to (reading?.series ?: stringResource(R.string.reader_hud_preview_series)),
        HudField.BOOK to (reading?.bookLabel(layout) ?: stringResource(R.string.reader_hud_preview_book)),
    )
    val top = hudBandHeight(layout, 0)
    val bottom = hudBandHeight(layout, 1)
    Box(modifier) {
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
            drawCircle(Color.Gray, minOf(h * .13f, w * .115f), Offset(w * .41f, h * .34f))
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
        if (returnHint != null) {
            // Even in overlay mode the hint must never paint over a header or footer.
            Box(
                Modifier.fillMaxSize().padding(top = top, bottom = bottom).clipToBounds(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    returnHint,
                    modifier = Modifier.background(Color.White).padding(horizontal = 8.dp, vertical = 4.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.Black,
                )
            }
        }
        if (top > 0.dp) HudBand(layout, 0, { values[it].orEmpty() }, Modifier.align(Alignment.TopCenter).height(top), status.wifi)
        if (bottom > 0.dp) HudBand(layout, 1, { values[it].orEmpty() }, Modifier.align(Alignment.BottomCenter).height(bottom), status.wifi)
    }
}
