package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonController
import kg.forester.sg.addons.AddonScreens
import kg.forester.sg.addons.AddonStore
import kg.forester.sg.addons.InstallKind
import kg.forester.sg.addons.MemoryAddonPrefs
import kg.forester.sg.data.NavMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Test 9: the screens of add-ons that are off leave the menu; the driver's menu (order, hidden) is never written. */
class AddonScreensTest {
    private val reg = AddonCatalog.registry
    private val all = Screen.entries.map { it.name }

    @Test fun switchedOffAddonsTakeTheirScreens() {
        val none = AddonScreens.filter(reg, emptySet(), all)
        assertFalse("Media" in none)
        assertFalse("Video" in none)
        assertFalse("Perf" in none)
        // the core stays
        listOf("Home", "Fuel", "Settings").forEach { assertTrue(it, it in none) }
        assertEquals(all, AddonScreens.filter(reg, reg.ids.toSet(), all))
        val media = AddonScreens.filter(reg, setOf(AddonCatalog.MEDIA), all)
        assertTrue("Media" in media)
        assertFalse("Video" in media)
        // the order is the menu's
        assertEquals(all.filter { it in none }, none)
    }

    @Test fun theMenuItselfIsUntouched() {
        val menu = NavMenu(listOf("Media", "Home", "Perf", "Fuel"), setOf("Video"))
        val order = menu.orderText()
        val hidden = menu.hiddenText()
        val c = AddonController(reg) { 1L }
        c.start(AddonStore(MemoryAddonPrefs(), reg), { InstallKind.EXISTING }, { true }, 1)
        c.set(AddonCatalog.MEDIA, false); c.set(AddonCatalog.PERF, false); c.set(AddonCatalog.VIDEO, false)
        AddonScreens.filter(reg, c.on, NavMenu.merge(menu.order, all))
        c.set(AddonCatalog.MEDIA, true); c.set(AddonCatalog.PERF, true); c.set(AddonCatalog.VIDEO, true)
        assertEquals(order, menu.orderText())
        assertEquals(hidden, menu.hiddenText())
        // what the menu shows with them on again is what it showed before
        assertEquals(NavMenu.merge(menu.order, all), NavMenu.merge(NavMenu.parse(order, hidden).order, all))
    }
}
