package eu.kanade.presentation.reader

import eu.kanade.tachiyomi.ui.reader.setting.HudField
import eu.kanade.tachiyomi.ui.reader.setting.HudItem
import eu.kanade.tachiyomi.ui.reader.setting.HudSlot
import eu.kanade.tachiyomi.ui.reader.setting.ReaderHudLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ReaderHudStatusTest {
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
