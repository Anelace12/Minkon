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
    fun twoTapsOnTheSameHideButtonCannotRemoveTheNewSelection() {
        val first = HudVisibilityEdit(original, slot, page.field, clearAll = false)
        assertEquals(wifi.field, first.after.initialHudField(slot))
        val second = HudVisibilityEdit(first.after, slot, page.field, clearAll = false)
        assertEquals(first.after, second.after)
        assertEquals(first.after, first.after.editVisibleItem(slot, page.field) { update(it.copy(visible = true)) })
        assertEquals(original, first.undo(second.after))
    }

    @Test
    fun styleAndReorderUseTheNewestSizesWithoutAffectingOtherCopies() {
        val larger = original.editVisibleItem(slot, page.field) { update(it.copy(size = it.size + 1)) }
        val colored = larger.editVisibleItem(slot, page.field) { update(it.copy(color = 0x444444)) }
        val moved = colored.editVisibleItem(slot, page.field) { move(it, 1) }
        assertEquals(listOf(wifi, page.copy(size = 19, color = 0x444444), other), moved.items)
        val hidden = moved.clear(slot)
        assertEquals(hidden, hidden.editVisibleItem(slot, page.field) { move(it, 1) })
    }

    @Test
    fun clearOnlyChangesOneSlotAndUndoDoesNotOverwriteSubsequentEdits() {
        val change = HudVisibilityEdit(original, slot, wifi.field, clearAll = true)
        assertEquals(listOf(page.copy(visible = false), wifi.copy(visible = false), other), change.after.items)
        assertEquals(original, change.undo(change.after))
        assertNull(change.undo(change.after.copy(reserve = false)))
        assertNull(change.undo(change.after.showField(HudField.BATTERY, slot)))
    }

    @Test
    fun editorFindsTheCurrentPageEvenAfterMovingItNextToOtherFields() {
        val layout = ReaderHudLayout.defaults(true, pageSlot = HudSlot.BOTTOM_LEFT)
        assertEquals(HudSlot.BOTTOM_LEFT, layout.initialHudSlot())
        assertEquals(HudField.PAGE, layout.initialHudField(HudSlot.BOTTOM_LEFT))
        assertEquals(HudSlot.BOTTOM_LEFT, layout.clear(HudSlot.BOTTOM_LEFT).initialHudSlot())
        assertEquals(HudSlot.BOTTOM_CENTER, original.initialHudSlot())
        assertEquals(other.slot, original.clear(slot).initialHudSlot())
        assertEquals(slot, original.copy(items = emptyList()).initialHudSlot())
    }

    @Test
    fun moveKeepsBothStylesAndUndoReturnsToTheSourceOnlyUntilTheNextEdit() {
        val target = HudSlot.TOP_LEFT
        val hidden = page.copy(slot = target, visible = false, size = 10, color = 0x111111)
        val source = original.copy(items = original.items + hidden)
        val change = HudVisibilityEdit(source, slot, page.field, clearAll = false, destination = target)
        assertEquals(listOf(hidden.copy(slot = slot), wifi, other, page.copy(slot = target)), change.after.items)
        assertEquals(change.after, ReaderHudLayout.decode(change.after.encode(), source))
        assertEquals(source, change.undo(change.after))
        assertNull(change.undo(change.after.add(HudField.CLOCK, slot)))
        assertEquals(source, change.after.moveTo(page.copy(slot = target), slot))
    }

    @Test
    fun movingDoesNotReplaceVisibleCopiesOrCombineBatteryVariants() {
        assertEquals(original, original.moveTo(page, other.slot))
        val battery = HudItem(HudField.BATTERY, other.slot, true)
        val layout = original.add(battery.field, battery.slot)
        assertEquals(layout, layout.moveTo(wifi, battery.slot))
        assertEquals(layout, layout.moveTo(battery, wifi.slot))
        assertEquals(layout, layout.moveTo(wifi, wifi.slot))
        val target = HudSlot.TOP_CENTER
        val moved = layout.moveTo(wifi, target)
        assertNull(moved.item(slot, wifi.field))
        assertEquals(wifi.copy(slot = target), moved.item(target, wifi.field))
        assertEquals(layout, moved.moveTo(wifi.copy(slot = target), slot))
    }
}
