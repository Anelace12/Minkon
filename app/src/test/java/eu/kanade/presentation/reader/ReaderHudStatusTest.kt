package eu.kanade.presentation.reader

import eu.kanade.tachiyomi.ui.reader.setting.HudBandStyle
import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderHudStatusTest {
    @Test
    fun longTitlesCanUseTheUnusedSpaceWithoutDisplacingThePageNumber() {
        assertEquals(HudBandWidths(320, 0, 0), hudBandWidths(320, 4, 600, 0, 0, false))
        assertEquals(HudBandWidths(260, 0, 56), hudBandWidths(320, 4, 600, 0, 56, false))
        assertEquals(HudBandWidths(158, 0, 158), hudBandWidths(320, 4, 600, 0, 600, false))
        assertEquals(HudBandWidths(0, 320, 0), hudBandWidths(320, 4, 0, 600, 0, false))
        assertEquals(HudBandWidths(128, 56, 40), hudBandWidths(320, 4, 600, 56, 40, true))
        assertEquals(HudBandWidths(76, 160, 76), hudBandWidths(320, 4, 600, 180, 600, true))
        assertEquals(HudBandWidths(38, 170, 60), hudBandWidths(320, 4, 38, 170, 60, true))
    }

    @Test
    fun pageCountersAtEitherEdgeCanBorrowWidthFromTitles() {
        assertEquals(HudBandWidths(180, 0, 136), hudBandWidths(320, 4, 180, 0, 600, false, leftPage = 180))
        assertEquals(HudBandWidths(136, 0, 180), hudBandWidths(320, 4, 600, 0, 180, false, rightPage = 180))
        assertEquals(HudBandWidths(110, 92, 40), hudBandWidths(320, 4, 110, 600, 40, false, leftPage = 110))
        assertEquals(HudBandWidths(40, 92, 110), hudBandWidths(320, 4, 40, 600, 110, false, rightPage = 110))
        assertEquals(HudBandWidths(148, 0, 149), hudBandWidths(301, 4, 600, 0, 600, false))
    }

    @Test
    fun minimumCounterWidthOverridesTheUsualShareOfLongTitles() {
        // The same double-page range at 8sp and at larger requested sizes.
        for (preferred in listOf(120, 171, 302, 480)) {
            val left = hudBandWidths(256, 4, preferred, 600, 0, false, leftPage = preferred, minimumPage = 120)
            val right = hudBandWidths(256, 4, 0, 600, preferred, false, rightPage = preferred, minimumPage = 120)
            assertEquals(HudBandWidths(minOf(preferred, 256), 0, 0), left)
            assertEquals(HudBandWidths(0, 0, left.left), right)
        }
        assertEquals(
            HudBandWidths(120, 53, 120),
            hudBandWidths(301, 4, 600, 600, 600, false, leftPage = 300, minimumPage = 120),
        )
        assertEquals(
            HudBandWidths(51, 210, 51),
            hudBandWidths(320, 4, 600, 630, 600, true, minimumPage = 210),
        )
        assertEquals(
            HudBandWidths(19, 0, 230),
            hudBandWidths(253, 4, 600, 0, 420, false, rightPage = 420, minimumPage = 230),
        )
    }

    @Test
    fun centerMovesOnlyEnoughToClearAnotherPageCounterOnEitherSide() {
        val left = hudBandWidths(257, 4, 120, 480, 600, true, leftPage = 120, minimumPage = 120)
        val right = hudBandWidths(257, 4, 600, 480, 120, true, rightPage = 120, minimumPage = 120)
        assertEquals(HudBandWidths(120, 120, 0), left)
        assertEquals(HudBandWidths(0, 120, 120), right)
        val first = intArrayOf(120, 120, 0)
        val second = intArrayOf(0, 120, 120)
        positionHudItems(first, 1, 257, 4, 1, 1, left)
        positionHudItems(second, 1, 257, 4, 1, 1, right)
        assertEquals(124, first[1])
        assertEquals(13, second[1])
        assertEquals(120, left.centerStart(120, 4))
        assertEquals(0, right.centerStart(120, 4))
        assertEquals(140, left.centerStart(281, 4))
    }

    @Test
    fun multipleCountersShareTightBandsBeforeDroppingDuplicateCopies() {
        for (mask in 1..7) {
            val left = if (mask and 1 != 0) 120 else 0
            val center = mask and 2 != 0
            val right = if (mask and 4 != 0) 480 else 0
            for (width in 0..500) {
                val band = hudBandWidths(width, 4, 700, 630, 800, center, left, right, minimumPage = 120)
                val x = band.centerStart(width - band.center, 4)
                assertTrue(band.left >= 0 && band.center >= 0 && band.right >= 0)
                assertTrue(x >= band.left && x + band.center <= width - band.right)
                val complete = (0..2).count { mask and (1 shl it) != 0 && band[it] >= 120 }
                assertEquals(minOf(mask.countOneBits(), width / 120), complete, "width=$width mask=$mask")
            }
        }
    }

    @Test
    fun narrowSlotGivesPagesPriorityWithoutReorderingOrChangingNeighboringSlots() {
        val fields = listOf(HudField.SERIES, HudField.CLOCK, HudField.PAGE, HudField.WIFI_BATTERY, HudField.BOOK)
        val items = fields.map { HudItem(it, HudSlot.TOP_RIGHT, true) }
        val wanted = intArrayOf(70, 300, 38, 96, 60, 20, 80)
        fitHudItems(items, 260, 4, wanted, start = 1)
        assertEquals(listOf(70, 30, 38, 96, 60, 20, 80), wanted.toList())
        fitHudItems(items, 180, 4, wanted, start = 1)
        assertEquals(listOf(70, 0, 38, 96, 38, 0, 80), wanted.toList())
        assertEquals(fields, items.map { it.field })
        val counter = intArrayOf(960)
        fitHudItems(listOf(items[2]), 59, 4, counter)
        assertEquals(59, counter.single())
    }

    @Test
    fun counterSharesASlotWithTimeUntilTheMinimumFontWouldClip() {
        val items = listOf(
            HudItem(HudField.CLOCK, HudSlot.TOP_CENTER, true),
            HudItem(HudField.PAGE, HudSlot.TOP_CENTER, true, 24),
            HudItem(HudField.BOOK, HudSlot.TOP_CENTER, true),
        )
        val wanted = intArrayOf(45, 180, 200)
        fitHudItems(items, 160, 4, wanted, minimumPage = 60)
        assertEquals(listOf(45, 111, 0), wanted.toList())
        val tiny = intArrayOf(45, 180, 200)
        fitHudItems(items, 71, 4, tiny, minimumPage = 60)
        assertEquals(listOf(0, 71, 0), tiny.toList())
        val noRoom = intArrayOf(45, 180, 200)
        fitHudItems(items, 48, 4, noRoom, minimumPage = 60)
        assertEquals(listOf(0, 48, 0), noRoom.toList())
    }

    @Test
    fun emptyLabelsAndHiddenTitlesDoNotShiftTheMeasuredCenterOrRightEdge() {
        val cells = intArrayOf(60, 0, 30, 0, 70, 0, 85, 0, 22, 0)
        positionHudItems(cells, 0, 400, 4, 0, 3)
        positionHudItems(cells, 1, 400, 4, 3, 3)
        positionHudItems(cells, 2, 400, 4, 6, 4)
        assertEquals(listOf(0, 0, 64, 0, 165, 0, 289, 0, 378, 0), cells.toList())
    }

    @Test
    fun crowdedLegacySlotsKeepTheirOrderAndNeverOverrunTheAllocatedColumn() {
        val fields = listOf(HudField.BATTERY, HudField.BOOK, HudField.PAGE, HudField.WIFI_BATTERY, HudField.CLOCK)
        val items = fields.map { HudItem(it, HudSlot.TOP_RIGHT, true) }
        for (width in 0..500) {
            val cells = intArrayOf(32, 200, 150, 60, 44)
            fitHudItems(items, width, 4, cells, minimumPage = 75)
            assertTrue(cells[2] >= minOf(width, 75))
            val positions = cells.copyOf()
            positionHudItems(positions, 2, width, 4, 0, cells.size)
            var edge = -4
            for (index in cells.indices) {
                if (cells[index] == 0) continue
                assertTrue(positions[index] >= edge + 4)
                edge = positions[index] + cells[index]
            }
            if (width > 0) assertEquals(width, edge)
        }
    }

    @Test
    fun previewUsesTheSamePageRangeAndOnlyShortensCatalogBooksWhenSeriesIsVisible() {
        val pages = ReaderPageDisplay(8, 9, 64)
        val book = "Sample · Vol. 3"
        val reading = HudReading("Sample", book, pages, komgaMetadata = true)
        val pageOnly = ReaderHudLayout.defaults(true)
        val withSeries = pageOnly.showField(HudField.SERIES, HudSlot.TOP_LEFT)
        assertEquals("8-9 / 64", reading.pages.counter)
        assertEquals("14%", reading.pages.percent)
        assertEquals(book, reading.bookLabel(pageOnly))
        assertEquals("Vol. 3", reading.bookLabel(withSeries))
        assertEquals(book, HudReading("Sample", book, pages, komgaMetadata = false).bookLabel(withSeries))
    }

    @Test
    fun previewSharesTheReadersLocalizedClockAndBatteryWidthAcrossPagesAndProfiles() {
        val state = HudState().apply {
            time = "5:05 AM"
            chargePct = 100
            wifi = HudWifiState.DISCONNECTED
        }
        val first = HudReading("A", "B", ReaderPageDisplay(1, 1, 24), false, state)
        val next = HudReading("A", "B", ReaderPageDisplay(2, 2, 24), false, state)
        val standard = ReaderHudLayout.defaults(false)
        val eink = ReaderHudLayout.defaults(true).showField(HudField.WIFI_BATTERY, HudSlot.BOTTOM_RIGHT)
        assertEquals("5:05 AM", first.state.preview(standard).time)
        assertEquals("100%", first.state.preview(standard).battery)
        assertEquals(HudPreviewStatus("5:05 AM", "100%", HudWifiState.DISCONNECTED, false), first.state.preview(eink))
        state.time = "17:06"
        for (charge in listOf(0, -1, 99)) {
            state.chargePct = charge
            val status = next.state.preview(eink)
            assertEquals(state.valueOf(HudField.CLOCK), status.time)
            assertEquals(state.valueOf(HudField.BATTERY), status.battery)
            assertEquals(state.valueOf(HudField.WIFI_BATTERY), status.battery)
            assertFalse(status.usesSamples)
        }
    }

    @Test
    fun alternateProfileOnlyUsesSamplesForVisibleFieldsMissingFromTheReader() {
        val state = HudState().apply {
            time = "09:41"
            chargePct = 100
            wifi = HudWifiState.CONNECTED
        }
        val layout = ReaderHudLayout.defaults(true).showField(HudField.WIFI_BATTERY, HudSlot.BOTTOM_RIGHT)
        state.clearUnused(clock = false, battery = true, network = false)
        val noClock = layout.clear(HudSlot.BOTTOM_LEFT)
        assertEquals(HudPreviewStatus("12:34", "100%", HudWifiState.UNKNOWN, true), state.preview(layout))
        assertFalse(state.preview(noClock).usesSamples)
        state.clearUnused(clock = false, battery = false, network = false)
        assertEquals("86%", state.preview(layout).battery)
        assertFalse(state.preview(noClock.clear(HudSlot.BOTTOM_RIGHT)).usesSamples)
        state.time = "10:01 AM"
        state.chargePct = 11
        assertEquals(HudPreviewStatus("10:01 AM", "11%", HudWifiState.UNKNOWN, false), state.preview(layout))
        assertEquals(HudPreviewStatus("12:34", "86%", HudWifiState.CONNECTED, true), HudPreviewStatus.Sample)
    }

    @Test
    fun shortLandscapePreservesTextAndShrinksOnlyTheActiveVerticalPadding() {
        val style = HudBandStyle(top = 32, bottom = 16, left = 23, right = 4, background = 0xFFFFFF)
        val layout = ReaderHudLayout.defaults(true).add(HudField.SERIES, HudSlot.TOP_LEFT)
            .copy(header = style, footer = style)
        val saved = layout.encode()
        val compact = layout.fitVerticalPadding(252f, 60f, 60f)
        assertEquals(style.copy(top = 16, bottom = 8), compact.header)
        assertEquals(compact.header, compact.footer)
        assertEquals(layout.items, compact.items)
        assertEquals(layout, layout.fitVerticalPadding(720f, 60f, 60f))
        assertEquals(layout, layout.fitVerticalPadding(252f, 0f, 60f))
        assertEquals(layout.copy(reserve = false), layout.copy(reserve = false).fitVerticalPadding(252f, 60f, 60f))
        assertEquals(style.copy(top = 0, bottom = 0), layout.fitVerticalPadding(96f, 60f, 60f).header)
        assertEquals(saved, layout.encode())
    }

    @Test
    fun slotsFitEvenWithOddWidthsLargePaddingAndVeryLittleSpace() {
        for (width in listOf(0, 1, 2, 3, 4, 11, 301, 768)) {
            for (middle in listOf(0, 54, 500)) {
                val (l, c, r) = hudBandWidths(width, 6, 50, middle, 600, false)
                assertTrue(l >= 0 && c >= 0 && r >= 0 && l + c + r <= width)
                if (c > 0) assertTrue(maxOf(l, r) <= (width - c) / 2)
            }
        }
    }

    @Test
    fun batteryAndWifiUseOneChargeValueIncludingZeroAndUnknown() {
        assertEquals(listOf(HudField.BATTERY, HudField.WIFI_BATTERY), HudField.entries.filter { it.showsBattery })
        assertEquals("0%", hudBatteryLabel(0))
        assertEquals("86%", hudBatteryLabel(86))
        assertEquals("100%", hudBatteryLabel(100))
        assertEquals("—", hudBatteryLabel(-1))
        assertEquals("—", hudBatteryLabel(101))
    }

    @Test
    fun unknownTransportIsDifferentFromDisconnected() {
        assertEquals(HudWifiState.CONNECTED, hudWifiState(true))
        assertEquals(HudWifiState.DISCONNECTED, hudWifiState(false))
        assertEquals(HudWifiState.UNKNOWN, hudWifiState(null))
    }

    @Test
    fun previousProfilesKeepPlainBatteryWithoutOptingIntoWifi() {
        val raw = "overlay;3,8,auto,3,8;3,8,auto,3,8;v2|BATTERY,TOP_RIGHT,true,16,000000"
        val defaults = ReaderHudLayout.defaults(true)
        val restored = ReaderHudLayout.decode(raw, defaults)
        assertEquals(raw, restored.encode())
        assertFalse(defaults.items.any { it.field == HudField.WIFI_BATTERY })
        assertEquals(HudField.BATTERY, restored.items.single().field)
    }

    @Test
    fun combinedStatusKeepsSlotStyleAndOrderWithoutChangingOtherCopies() {
        val old = ReaderHudLayout.defaults(false)
        val item = HudItem(HudField.WIFI_BATTERY, HudSlot.TOP_LEFT, true, 18, 0x224466)
        val updated = old.add(HudField.CLOCK, item.slot)
            .add(item.field, item.slot).update(item).move(item, -1)
            .add(item.field, HudSlot.BOTTOM_RIGHT)
        val restored = ReaderHudLayout.decode(updated.encode(), old)
        assertEquals(updated, restored)
        assertEquals(item, restored.items.first { it.slot == item.slot && it.visible })
        assertEquals(
            listOf(HudField.BATTERY, HudField.WIFI_BATTERY),
            restored.items.filter { it.slot == HudSlot.BOTTOM_RIGHT && it.visible }.map { it.field },
        )
        val cleared = restored.clear(HudSlot.BOTTOM_RIGHT).clear(item.slot)
        assertFalse(cleared.items.any { it.visible && it.field == HudField.WIFI_BATTERY })
        assertEquals(item, cleared.add(item.field, item.slot).item(item.slot, item.field))
    }
}
