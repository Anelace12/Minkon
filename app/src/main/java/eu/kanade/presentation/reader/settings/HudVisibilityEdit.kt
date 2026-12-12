package eu.kanade.presentation.reader.settings

import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout

/** One reversible change within one HUD profile. Never replace intervening edits. */
internal class HudVisibilityEdit(
    private val before: ReaderHudLayout,
    val slot: HudSlot,
    val field: HudField,
    val clearAll: Boolean,
) {
    val after = if (clearAll) {
        before.clear(slot)
    } else {
        before.item(slot, field)?.let { before.update(it.copy(visible = false)) } ?: before
    }

    fun undo(current: ReaderHudLayout): ReaderHudLayout? = before.takeIf { current == after }
}
