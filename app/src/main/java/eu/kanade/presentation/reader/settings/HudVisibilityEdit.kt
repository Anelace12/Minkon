package eu.kanade.presentation.reader.settings

import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout

internal fun ReaderHudLayout.initialHudSlot(): HudSlot {
    val pages = items.filter { it.field == HudField.PAGE }
    return pages.firstOrNull { it.visible && it.slot == HudSlot.BOTTOM_CENTER }?.slot
        ?: pages.firstOrNull { it.visible }?.slot
        ?: pages.firstOrNull()?.slot
        ?: HudSlot.BOTTOM_CENTER
}

internal fun ReaderHudLayout.initialHudField(slot: HudSlot): HudField =
    if (item(slot, HudField.PAGE)?.visible == true) HudField.PAGE
    else items.firstOrNull { it.slot == slot && it.visible }?.field ?: HudField.PAGE

/** Apply a button from the last drawn frame to the same item in the latest saved layout. */
internal fun ReaderHudLayout.editVisibleItem(
    slot: HudSlot,
    field: HudField,
    edit: ReaderHudLayout.(HudItem) -> ReaderHudLayout,
): ReaderHudLayout {
    val current = item(slot, field)?.takeIf { it.visible } ?: return this
    return edit(current)
}

/** One reversible change within one HUD profile. Never replace intervening edits. */
internal class HudVisibilityEdit(
    private val before: ReaderHudLayout,
    val slot: HudSlot,
    val field: HudField,
    val clearAll: Boolean,
    val destination: HudSlot? = null,
) {
    val after = when {
        clearAll -> before.clear(slot)
        destination != null -> before.item(slot, field)?.let { before.moveTo(it, destination) } ?: before
        else -> before.item(slot, field)?.let { before.update(it.copy(visible = false)) } ?: before
    }

    fun undo(current: ReaderHudLayout): ReaderHudLayout? = before.takeIf { current == after }
}
