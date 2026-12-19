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

    // Activity state only. Reuse the layout codec so hidden copies, order, margins
    // and colours survive rotation without persisting an undo stack in preferences.
    fun save(profile: String): List<String> = listOf(
        profile, before.encode(), slot.name, field.name, clearAll.toString(), destination?.name.orEmpty(),
    )

    companion object {
        fun restore(saved: List<String>, profile: String, current: ReaderHudLayout): HudVisibilityEdit? {
            if (saved.size != 6 || saved[0] != profile) return null
            val before = ReaderHudLayout.decode(saved[1], current)
            // The preference decoder tolerates partial input. Undo must be lossless.
            if (before.encode() != saved[1]) return null
            val slot = HudSlot.entries.find { it.name == saved[2] } ?: return null
            val field = HudField.entries.find { it.name == saved[3] } ?: return null
            val clearAll = saved[4].toBooleanStrictOrNull() ?: return null
            val destination = saved[5].takeIf { it.isNotEmpty() }?.let { name ->
                HudSlot.entries.find { it.name == name } ?: return null
            }
            if (before.item(slot, field)?.visible != true || (clearAll && destination != null)) return null
            val edit = HudVisibilityEdit(before, slot, field, clearAll, destination)
            return edit.takeIf { before != current && it.after == current }
        }
    }
}
