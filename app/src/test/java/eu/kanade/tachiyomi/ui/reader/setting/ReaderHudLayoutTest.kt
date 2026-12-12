package eu.kanade.tachiyomi.ui.reader.setting

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderHudLayoutTest {
    @Test
    fun wifiReplacesOnlyTheBatteryAtThisPositionWithoutLosingOrderOrStyle() {
        val slot = HudSlot.BOTTOM_RIGHT
        val battery = HudItem(HudField.BATTERY, slot, true, 18, 0x404040)
        val other = battery.copy(slot = HudSlot.TOP_RIGHT)
        val clock = HudItem(HudField.CLOCK, slot, true)
        val layout = ReaderHudLayout(true, listOf(battery, clock, other))
        val combined = layout.showField(HudField.WIFI_BATTERY, slot)
        assertEquals(listOf(battery.copy(field = HudField.WIFI_BATTERY), clock, other), combined.items)
        assertEquals(combined, ReaderHudLayout.decode(combined.encode(), layout))
        assertEquals(layout, combined.showField(HudField.BATTERY, slot))
    }

    @Test
    fun profileDefaultsAndLegacyMigration() {
        val standard = ReaderHudLayout.defaults(false)
        assertFalse(standard.reserve)
        assertEquals(listOf(HudField.CLOCK, HudField.PAGE, HudField.BATTERY), standard.items.filter { it.visible }.map { it.field })
        val migrated = ReaderHudLayout.defaults(true, false, HudSlot.BOTTOM_RIGHT)
        assertTrue(migrated.reserve)
        val page = migrated.items.single { it.field == HudField.PAGE }
        assertFalse(page.visible)
        assertEquals(HudSlot.BOTTOM_RIGHT, page.slot)
    }

    @Test
    fun sameSlotOrderAndSizesSurviveRoundTrip() {
        val initial = ReaderHudLayout.defaults(true)
        val page = initial.items.single { it.field == HudField.PAGE }.copy(slot = HudSlot.BOTTOM_LEFT, size = 20)
        val configured = initial.remove(HudField.PAGE, HudSlot.BOTTOM_CENTER).add(page.field, page.slot).update(page).move(page, -1)
        assertEquals(listOf(HudField.PAGE, HudField.CLOCK), configured.items.filter { it.slot == page.slot }.map { it.field })
        assertEquals(configured, ReaderHudLayout.decode(configured.encode(), initial))
    }

    @Test
    fun incompleteConfigurationPreservesSixDistinctItems() {
        val initial = ReaderHudLayout.defaults(true)
        val decoded = ReaderHudLayout.decode("overlay|CLOCK,TOP_CENTER,true,999|CLOCK,BAD,true,0|unknown", initial)
        assertEquals(6, decoded.items.distinctBy { it.field }.size)
        assertEquals(HudItem(HudField.CLOCK, HudSlot.TOP_CENTER, true, 36), decoded.items.first())
        assertEquals(initial, ReaderHudLayout.decode("", initial))
    }

    @Test
    fun upgradesHandEditedV1LayoutWithoutMovingOrReorderingItems() {
        val legacy = "overlay|BATTERY,TOP_RIGHT,true,17|PAGE,TOP_RIGHT,true,19|BOOK,TOP_CENTER,false,10|" +
            "CLOCK,BOTTOM_LEFT,true,8|PERCENT,BOTTOM_CENTER,true,24|SERIES,BOTTOM_RIGHT,false,13"
        val layout = ReaderHudLayout.decode(legacy, ReaderHudLayout.defaults(true))
        assertFalse(layout.reserve)
        assertEquals(listOf(HudField.BATTERY, HudField.PAGE), layout.items.filter { it.slot == HudSlot.TOP_RIGHT }.map { it.field })
        assertEquals(listOf(17, 19, 10, 8, 24, 13), layout.items.map { it.size })
        assertFalse(layout.items.single { it.field == HudField.BOOK }.visible)
        assertTrue(layout.items.all { it.color == 0 })
        assertEquals(HudBandStyle(), layout.header)
        assertEquals(HudBandStyle(), layout.footer)
        assertEquals(layout, ReaderHudLayout.decode(layout.encode(), ReaderHudLayout.defaults(false)))
    }

    @Test
    fun customStylesRemainIndependentAndSurviveRestarts() {
        val initial = ReaderHudLayout.defaults(true)
        val clock = initial.items.first { it.field == HudField.CLOCK }
        val configured = initial.update(clock.copy(color = 0xB74815, size = 36))
            .withBand(0, HudBandStyle(top = 9, bottom = 9, left = 17, right = 17, background = 0x000000))
            .withBand(1, HudBandStyle(top = 2, bottom = 2, left = 0, right = 0, background = 0xACDEFF))
            .add(HudField.CLOCK, HudSlot.BOTTOM_RIGHT)
        val restored = ReaderHudLayout.decode(configured.encode(), ReaderHudLayout.defaults(false))
        assertEquals(configured, restored)
        assertEquals(listOf(HudField.BATTERY, HudField.CLOCK), restored.items.filter { it.slot == HudSlot.BOTTOM_RIGHT }.map { it.field })
        assertEquals(null, initial.footer.background)
        assertEquals(HudBandStyle(), initial.header)
        assertEquals(0x00ABC3, parseHudColor("#00abC3"))
        assertEquals("00ABC3", hudHex(0x00ABC3))
        assertEquals(null, parseHudColor("fffzzz"))
    }

    @Test
    fun malformedNewStyleDoesNotDiscardFieldPlacementOrVisibility() {
        val encoded = "reserve;70,-9,bad;0,22,000000|CLOCK,TOP_LEFT,false,16,bad"
        val layout = ReaderHudLayout.decode(encoded, ReaderHudLayout.defaults(true))
        assertEquals(HudBandStyle(32, 32, 0, 0), layout.header)
        assertEquals(HudBandStyle(0, 0, 22, 22, 0), layout.footer)
        assertEquals(HudItem(HudField.CLOCK, HudSlot.TOP_LEFT, false, 16, 0), layout.items.first())
    }

    @Test
    fun monochromeProfileDerivesNeutralInkAndKeepsTheOriginalColorLayout() {
        val original = ReaderHudLayout.defaults(true)
        val page = original.items.single { it.field == HudField.PAGE }
        val color = original.update(page.copy(color = 0xDC2222, size = 19))
            .withBand(0, HudBandStyle(9, 9, 5, 5, 0x0080FF))
        val mono = ReaderHudLayout.decode(color.encode(), original).monochrome()
        val neutral = mono.items.single { it.field == HudField.PAGE }
        assertEquals(19, neutral.size)
        assertEquals(grayRgb(grayTone(0xDC2222)), neutral.color)
        assertEquals(grayRgb(grayTone(0x0080FF)), mono.header.background)
        assertEquals(null, mono.footer.background)
        assertEquals(mono, mono.monochrome())
        assertEquals(0xDC2222, color.items.single { it.field == HudField.PAGE }.color)
        assertEquals(0x0080FF, color.header.background)
    }

    @Test
    fun monochromeOverlayPreservesOpacityAndNeutralValues() {
        for (tone in 0..255) {
            val rgb = grayRgb(tone)
            assertEquals(tone, grayTone(rgb))
            assertEquals((64 shl 24) or rgb, grayFilter((64 shl 24) or rgb))
        }
        val legacy = 0x5AFF0000
        assertEquals(0x5A4C4C4C, grayFilter(legacy))
        assertEquals(0x000000, grayRgb(-1))
        assertEquals(0xFFFFFF, grayRgb(1024))
    }

    @Test
    fun sameFieldInHeaderAndFooterKeepsIndependentSettingsAcrossRestart() {
        val base = ReaderHudLayout.defaults(true)
        val both = base.add(HudField.PAGE, HudSlot.TOP_CENTER)
            .update(HudItem(HudField.PAGE, HudSlot.TOP_CENTER, true, 23, 0xA02030))
        val restored = ReaderHudLayout.decode(both.encode(), base)
        assertEquals(2, restored.items.count { it.field == HudField.PAGE && it.visible })
        assertEquals(HudItem(HudField.PAGE, HudSlot.BOTTOM_CENTER, true), restored.item(HudSlot.BOTTOM_CENTER, HudField.PAGE))
        assertEquals(HudItem(HudField.PAGE, HudSlot.TOP_CENTER, true, 23, 0xA02030), restored.item(HudSlot.TOP_CENTER, HudField.PAGE))
        val mono = restored.monochrome()
        assertEquals(0, mono.item(HudSlot.BOTTOM_CENTER, HudField.PAGE)?.color)
        assertEquals(grayRgb(grayTone(0xA02030)), mono.item(HudSlot.TOP_CENTER, HudField.PAGE)?.color)
    }

    @Test
    fun slotEditsDoNotChangeOtherCopiesAndRemovedItemsStayRemoved() {
        val base = ReaderHudLayout.defaults(true)
        val top = base.add(HudField.CLOCK, HudSlot.TOP_LEFT).add(HudField.PAGE, HudSlot.TOP_LEFT)
        val clock = top.item(HudSlot.TOP_LEFT, HudField.CLOCK)!!
        val ordered = top.move(top.item(HudSlot.TOP_LEFT, HudField.PAGE)!!, -1)
        val configured = ordered.update(clock.copy(visible = false, size = 28, color = 0xCC6633))
            .remove(HudField.BOOK, HudSlot.TOP_RIGHT)
            .withBand(0, HudBandStyle(7, 7, 11, 11, 0xABCDEF))
        val restored = ReaderHudLayout.decode(configured.encode(), base)
        assertEquals(configured, restored)
        assertEquals(HudItem(HudField.CLOCK, HudSlot.BOTTOM_LEFT, true), restored.item(HudSlot.BOTTOM_LEFT, HudField.CLOCK))
        assertEquals(HudItem(HudField.PAGE, HudSlot.BOTTOM_CENTER, true), restored.item(HudSlot.BOTTOM_CENTER, HudField.PAGE))
        assertEquals(null, restored.item(HudSlot.TOP_RIGHT, HudField.BOOK))
        assertEquals(listOf(HudField.SERIES, HudField.PAGE, HudField.CLOCK), restored.items.filter { it.slot == HudSlot.TOP_LEFT }.map { it.field })
        assertEquals(HudBandStyle(), restored.footer)
    }

    @Test
    fun removingOnePositionKeepsOtherCopyAndLegacyHiddenItemCanBeAddedAgain() {
        val base = ReaderHudLayout.defaults(false)
        val withTwoPages = base.add(HudField.PAGE, HudSlot.TOP_CENTER)
        val removed = withTwoPages.remove(HudField.PAGE, HudSlot.TOP_CENTER)
        val restored = ReaderHudLayout.decode(removed.encode(), base)
        assertEquals(null, restored.item(HudSlot.TOP_CENTER, HudField.PAGE))
        assertEquals(HudItem(HudField.PAGE, HudSlot.BOTTOM_CENTER, true), restored.item(HudSlot.BOTTOM_CENTER, HudField.PAGE))

        val legacyHidden = ReaderHudLayout.decode("overlay|PAGE,TOP_CENTER,false,19", base)
        val shown = legacyHidden.add(HudField.PAGE, HudSlot.TOP_CENTER)
        assertEquals(HudItem(HudField.PAGE, HudSlot.TOP_CENTER, true, 19), shown.item(HudSlot.TOP_CENTER, HudField.PAGE))
    }

    @Test
    fun blankClearsOnlySelectedSlotAndRestoresItemAppearanceWhenAddedAgain() {
        val base = ReaderHudLayout.defaults(false)
        val slot = HudSlot.TOP_CENTER
        val styled = base.add(HudField.PAGE, slot).add(HudField.CLOCK, slot)
            .update(HudItem(HudField.PAGE, slot, true, 21, 0xABCDEF))
            .update(HudItem(HudField.CLOCK, slot, true, 18, 0x123456))
        val blank = ReaderHudLayout.decode(styled.clear(slot).encode(), base)
        assertTrue(blank.items.none { it.slot == slot && it.visible })
        assertEquals(HudItem(HudField.PAGE, HudSlot.BOTTOM_CENTER, true), blank.item(HudSlot.BOTTOM_CENTER, HudField.PAGE))
        assertEquals(HudItem(HudField.CLOCK, HudSlot.BOTTOM_LEFT, true), blank.item(HudSlot.BOTTOM_LEFT, HudField.CLOCK))
        assertEquals(styled.items.filter { it.slot == slot }.map { it.field }, blank.items.filter { it.slot == slot }.map { it.field })
        assertEquals(HudItem(HudField.PAGE, slot, true, 21, 0xABCDEF), blank.add(HudField.PAGE, slot).item(slot, HudField.PAGE))
        assertEquals(HudItem(HudField.CLOCK, slot, true, 18, 0x123456), blank.add(HudField.CLOCK, slot).item(slot, HudField.CLOCK))
    }
}
