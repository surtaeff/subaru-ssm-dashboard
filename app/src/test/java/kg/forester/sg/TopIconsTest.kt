package kg.forester.sg

import kg.forester.sg.data.InstalledApp
import kg.forester.sg.data.Shortcut
import kg.forester.sg.data.DeviceBattery
import kg.forester.sg.data.TopIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The header's app slots: each chosen by itself, replaced or cleared; the old «first N launch buttons» carried over. */
class TopIconsTest {
    private val nav = Shortcut(1, "Навигатор", "ru.yandex.yandexnavi", "navigation", true)
    private val music = Shortcut(2, "Музыка", "com.syu.music", "music", false)
    private val tube = Shortcut(7, "Видео", "com.google.android.youtube", "youtube", false)
    private val list = listOf(nav, music, tube)

    @Test fun theOldCountIsTheFirstLaunchButtons() {
        val old = TopIcons(slots = TopIcons.legacy(2))
        assertEquals(listOf(TopIcons.Slot.Launch(nav), TopIcons.Slot.Launch(music)), old.resolved(list))
        // as before: fewer buttons than the count, fewer icons
        assertEquals(1, old.resolved(listOf(nav)).size)
        assertEquals(TopIcons.MAX_APPS, TopIcons.legacy(9).size)
        assertEquals(0, TopIcons.legacy(0).size)
    }

    @Test fun changingASlotPinsTheOthers() {
        val old = TopIcons(slots = TopIcons.legacy(2))
        val t = old.withSlot(0, TopIcons.ofApp(InstalledApp("Карты", "com.google.android.apps.maps", null)), list)
        assertEquals(listOf("app:com.google.android.apps.maps", "sc:2"), t.slots)
        // the launch buttons reordered: the header keeps its choice
        assertEquals(listOf(TopIcons.Slot.App("com.google.android.apps.maps"), TopIcons.Slot.Launch(music)), t.resolved(listOf(tube, music, nav)))
    }

    @Test fun addReplaceClear() {
        var t = TopIcons()
        t = t.withSlot(0, "sc:7", list)
        t = t.withSlot(1, TopIcons.ofApp(InstalledApp("Настройки", "com.android.settings", null, "com.android.settings.Settings")), list)
        t = t.withSlot(2, "sc:1", list)
        // a fourth is not taken
        t = t.withSlot(3, "sc:2", list)
        assertEquals(listOf("sc:7", "app:com.android.settings/com.android.settings.Settings", "sc:1"), t.slots)
        assertEquals(TopIcons.Slot.App("com.android.settings", "com.android.settings.Settings"), t.resolved(list)[1])
        t = t.withSlot(1, "sc:2", list)
        assertEquals(listOf("sc:7", "sc:2", "sc:1"), t.slots)
        t = t.withoutSlot(0, list)
        assertEquals(listOf("sc:2", "sc:1"), t.slots)
    }

    @Test fun anOldCountPastTheButtonsIsNoSlots() {
        // «3» with one launch button: one icon, not two false «Кнопка запуска удалена» rows
        assertEquals(listOf("#0"), TopIcons.legacy(3, shortcuts = 1))
        assertEquals(0, TopIcons.legacy(3, shortcuts = 0).size)
        assertEquals(2, TopIcons.legacy(2, shortcuts = 5).size)
        val old = TopIcons(slots = TopIcons.legacy(3))
        assertEquals(listOf("#0"), old.capped(listOf(nav)).slots)
        // changing a slot migrates without them
        assertEquals(listOf("sc:1"), old.withoutSlot(1, listOf(nav)).slots)
        assertEquals(listOf("sc:7"), old.withSlot(0, "sc:7", listOf(nav)).slots)
        assertEquals(listOf("sc:1", "sc:7"), old.withSlot(1, "sc:7", listOf(nav)).slots)
        // a slot the driver chose stays, its button removed or not
        assertEquals(listOf("sc:99", "app:x"), TopIcons(slots = listOf("sc:99", "#5", "app:x")).capped(list).slots)
    }

    @Test fun aRemovedLaunchButtonLeavesNoIcon() {
        val t = TopIcons(slots = listOf("sc:2", "sc:99"))
        assertEquals(listOf(TopIcons.Slot.Launch(music)), t.resolved(list))
        assertNull(TopIcons.resolve("sc:99", list))
        assertNull(TopIcons.resolve("rubbish", list))
        assertNull(TopIcons.resolve("app:", list))
    }

    @Test fun aSlotWithAndWithoutAnActivity() {
        // kept before beta22: the package alone
        assertEquals(listOf(TopIcons.Slot.App("com.syu.settings")), TopIcons(slots = TopIcons.parse("app:com.syu.settings")).resolved(list))
        // one of its icons
        val reboot = TopIcons.Slot.App("com.syu.settings", "com.syu.settings.Reboot")
        assertEquals("app:com.syu.settings/com.syu.settings.Reboot", reboot.key)
        assertEquals(listOf(reboot), TopIcons(slots = TopIcons.parse(TopIcons.format(listOf(reboot.key)))).resolved(list))
        assertEquals("app:com.syu.settings", TopIcons.Slot.App("com.syu.settings").key)
    }

    @Test fun storedAndReadBack() {
        val slots = listOf("sc:7", "app:com.android.settings/com.android.settings.Settings", "#0")
        assertEquals(slots, TopIcons.parse(TopIcons.format(slots)))
        assertEquals(emptyList<String>(), TopIcons.parse(""))
        assertEquals(3, TopIcons.parse("a|b|c|d").size)
    }

    @Test fun `the device's charge is told in per cent, and low only with nothing feeding it`() {
        val charging = android.os.BatteryManager.BATTERY_STATUS_CHARGING; val running = android.os.BatteryManager.BATTERY_STATUS_DISCHARGING
        assertEquals(DeviceBattery.State(87, false), DeviceBattery.of(87, 100, running, true))
        assertEquals(DeviceBattery.State(50, true), DeviceBattery.of(128, 255, charging, true))
        assertEquals(DeviceBattery.State(100, true), DeviceBattery.of(100, 100, android.os.BatteryManager.BATTERY_STATUS_FULL, true))
        val low = DeviceBattery.of(20, 100, running, true)!!
        assertEquals(true, low.low); assertEquals(false, low.critical)
        assertEquals(true, DeviceBattery.of(10, 100, running, true)!!.critical)
        assertEquals(false, DeviceBattery.of(5, 100, charging, true)!!.low)
        // a head unit: no battery, or a broadcast that gives no level
        assertNull(DeviceBattery.of(50, 100, running, false))
        assertNull(DeviceBattery.of(-1, 100, running, true))
        assertNull(DeviceBattery.of(50, 0, running, true))
        // the header counts its room like the network's, and changing the apps' slots keeps the switch
        val on = TopIcons(charge = true)
        assertEquals(true, on.withSlot(0, "sc:1", emptyList()).charge)
        val plain = kg.forester.sg.ui.headerPlan(640f, 56f, 16f, 13f, logo = false, demo = false, status = false, valuesWanted = 2)
        val with = kg.forester.sg.ui.headerPlan(640f, 56f, 16f, 13f, logo = false, demo = false, status = false, valuesWanted = 2, extraDp = kg.forester.sg.ui.chargeIconDp(22f))
        assertEquals(true, with.nameDp > 0f && with.values <= plain.values)
    }
}
