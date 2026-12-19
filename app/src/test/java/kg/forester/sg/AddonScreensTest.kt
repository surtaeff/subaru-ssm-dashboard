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

    /**
     * An install updated with everything on is the usual case and nothing is wrong with it: the load meter says
     * «полная» in the accent, no red anywhere on the screen unless something failed (a pack's error line).
     */
    @Test fun everythingOnDoesNotLookLikeAnError() {
        assertEquals(listOf("небольшая", "средняя", "полная"), kg.forester.sg.ui.AddonLoad.TITLES)
        assertEquals(2, kg.forester.sg.ui.AddonLoad.of(reg.all.sumOf { it.weight }))
        val ui = java.io.File("src/main/java/kg/forester/sg/ui/AddonsScreen.kt").readText()
        fun part(from: String, to: String) = ui.substring(ui.indexOf(from), ui.indexOf(to))
        listOf(
            part("private fun LoadMeter(", "private fun ProfileSegment("),
            part("private fun AddonCard(", "private fun LoadPill("),
            part("fun AddonsScreen()", "private fun snapshotWhy("),
        ).forEach { assertFalse(it, it.contains("C.Red")) }
        val hooks = java.io.File("src/main/java/kg/forester/sg/ui/AddonHooks.kt").readText()
        val tint = hooks.substring(hooks.indexOf("fun addonTint("), hooks.indexOf("fun CarPackMark("))
        assertFalse(tint, tint.contains("C.Red"))
    }

    /** The banner's «Вернуть как было» after «Включить всё» is an undo: the stack is as before it. */
    @Test fun theAllOnBannerUndoes() {
        val ui = java.io.File("src/main/java/kg/forester/sg/ui/AddonsScreen.kt").readText()
        val banner = ui.substring(ui.indexOf("AddonBanner(\"Включено всё\""), ui.indexOf("AnimatedVisibility(alsoNote"))
        assertTrue(banner, banner.contains("Addons.controller.undo()"))
        assertFalse(banner, banner.contains("controller.apply("))
        val c = AddonController(reg) { 1000L }.also { it.start(AddonStore(MemoryAddonPrefs(), reg), { InstallKind.EXISTING }, { true }, 1) }
        c.set(AddonCatalog.MEDIA, false)
        val before = c.state.value
        c.apply(kg.forester.sg.addons.AddonOps.allOn(reg, c.on), "all on (by user)")
        c.undo()
        assertEquals(before.on, c.on)
        assertEquals(before.undo.items, c.state.value.undo.items)
    }

    /**
     * After the update an SH owner's car is a pack still on its way: «Главная» says which body and how far, and offers
     * the download by hand when it failed or waits for the network (spec 8.7), right over the stand-in SG5.
     */
    @Test fun homeSaysWhichBodyIsComing() {
        val home = java.io.File("src/main/java/kg/forester/sg/ui/HomeScreen.kt").readText()
        val car = home.substring(home.indexOf("private fun LiveCar("), home.indexOf("private fun LiveDial("))
        assertTrue(car, car.contains("CarPackStatus("))
        val hooks = java.io.File("src/main/java/kg/forester/sg/ui/AddonHooks.kt").readText()
        val st = hooks.substring(hooks.indexOf("fun CarPackStatus("))
        assertTrue(st.contains("AutoPacks.neededNow()"))
        assertTrue("gone once the body is here", st.contains("if (here) return"))
        assertTrue(st.contains("T(p.title,"))
        assertTrue("a retry by hand", st.contains("AutoPacks.want(ctx, pack, byUser = true)"))
        assertFalse(st, st.contains("C.Red"))
    }
}

