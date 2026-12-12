package eu.kanade.presentation.reader.settings

import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HudVisibilityEditTest {
    private val slot = HudSlot.BOTTOM_CENTER
    private val page = HudItem(HudField.PAGE, slot, true, 18, 0x333333)
    private val wifi = HudItem(HudField.WIFI_BATTERY, slot, true, 15, 0x555555)
    private val other = page.copy(slot = HudSlot.TOP_RIGHT)
    private val original = ReaderHudLayout(true, listOf(page, wifi, other))

    @Test
    fun hideOnlyChangesOneFieldAndUndoRestoresItsOrderAndStyle() {
        val change = HudVisibilityEdit(original, slot, page.field, clearAll = false)
        assertEquals(listOf(page.copy(visible = false), wifi, other), change.after.items)
        assertEquals(original, change.undo(change.after))
    }

    @Test
    fun clearOnlyChangesOneSlotAndUndoDoesNotOverwriteSubsequentEdits() {
        val change = HudVisibilityEdit(original, slot, wifi.field, clearAll = true)
        assertEquals(listOf(page.copy(visible = false), wifi.copy(visible = false), other), change.after.items)
        assertEquals(original, change.undo(change.after))
        assertNull(change.undo(change.after.copy(reserve = false)))
        assertNull(change.undo(change.after.showField(HudField.BATTERY, slot)))
    }
}
