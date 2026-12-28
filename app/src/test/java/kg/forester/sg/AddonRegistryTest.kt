package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonProfile
import kg.forester.sg.data.BOX_VALUES
import kg.forester.sg.data.LPG_CARDS
import kg.forester.sg.data.OUT_WIDGETS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonRegistryTest {
    private val reg = AddonCatalog.registry

    /** The ids are saved in the addons prefs: renaming one switches it off for everybody. */
    @Test fun idsAreTheSavedOnes() {
        assertEquals(
            listOf("car3d", "media", "video", "maps", "voice_alerts", "voice_assistant", "perf", "motion", "sensorbox", "wideband", "usb_screen", "tpms", "lpg", "rom_editor"),
            reg.ids,
        )
        assertEquals(reg.ids.size, reg.ids.toSet().size)
    }

    @Test fun everyAddonHasItsTexts() {
        reg.all.forEach {
            assertTrue(it.id, it.title.isNotBlank() && it.description.isNotBlank() && it.icon.isNotBlank())
            assertTrue(it.id, it.stops.isNotEmpty())
            assertTrue(it.id, it.weight in 0..3)
        }
    }

    @Test fun linksPointToAddonsAndHaveNoCycle() {
        reg.all.forEach { a ->
            (a.requires + a.soft).forEach { assertTrue("${a.id} → $it", reg[it] != null) }
            assertTrue(a.id, a.id !in reg.withRequired(a.requires))
        }
    }

    @Test fun legacySwitchesAreOnlyTheThreeOldOnes() {
        assertEquals(mapOf("video" to "video", "perf" to "perf", "motion" to "motion"), reg.all.filter { it.legacyKey != null }.associate { it.id to it.legacyKey })
    }

    @Test fun profilesAreExact() {
        assertEquals(emptySet<String>(), reg.profile(AddonProfile.MINIMUM))
        assertEquals(setOf("car3d", "media", "maps", "voice_alerts", "perf", "motion"), reg.profile(AddonProfile.STANDARD))
        assertEquals(reg.ids.toSet(), reg.profile(AddonProfile.ALL))
    }

    @Test fun cardsHaveTheirOwners() {
        assertEquals("car3d", reg.ownerOfCard("car3d"))
        assertEquals("media", reg.ownerOfCard("player"))
        listOf("minimap", "navmap", "navcluster").forEach { assertEquals(it, "maps", reg.ownerOfCard(it)) }
        listOf("gmeter", "incline", "gforce", "p_tilt", "p_gradar").forEach { assertEquals(it, "motion", reg.ownerOfCard(it)) }
        listOf("run", "peaks", "p_accel", "p_brake").forEach { assertEquals(it, "perf", reg.ownerOfCard(it)) }
        (BOX_VALUES + OUT_WIDGETS).forEach { assertEquals(it, "sensorbox", reg.ownerOfCard(it)) }
        LPG_CARDS.forEach { assertEquals(it, "lpg", reg.ownerOfCard(it)) }
        assertEquals("tpms", reg.ownerOfCard("tyres"))
        assertEquals("wideband", reg.ownerOfCard("wideband_afr"))
        // the core
        listOf("rpm", "coolant", "speed", "afr", "gearsel", "defi", "p_turbo", "can_C1", "tach").forEach { assertNull(it, reg.ownerOfCard(it)) }
    }

    @Test fun screensHaveTheirOwners() {
        assertEquals("media", reg.ownerOfScreen("Media"))
        assertEquals("video", reg.ownerOfScreen("Video"))
        assertEquals("perf", reg.ownerOfScreen("Perf"))
        assertEquals("rom_editor", reg.ownerOfScreen("Roms"))
        listOf("Home", "Mine", "Drive", "Fuel", "Gearbox", "Battery", "Dtc", "Sensors", "Health", "Log", "Apps", "Settings").forEach { assertNull(it, reg.ownerOfScreen(it)) }
    }

    /** Every Screen an add-on names exists, so a rename of the enum doesn't silently leave a screen in the menu. */
    @Test fun ownedScreensExist() {
        val names = Screen.entries.map { it.name }.toSet()
        reg.all.flatMap { it.screens }.forEach { assertTrue(it, it in names) }
    }

    /**
     * The card shows [kg.forester.sg.addons.Addon.lead] in up to three lines: short enough never to end in «…» mid-word
     * (the full descriptions were cut at «окраск…», «TorrServ…»; at 1280×720 a card holds ~27 characters a line); the
     * whole text stays in the details sheet.
     */
    @Test fun everyCardLineFitsAndTheFullTextIsKept() {
        reg.all.forEach {
            assertTrue(it.id, it.lead.isNotBlank() && it.lead.length <= kg.forester.sg.addons.Addon.LEAD_MAX)
            assertTrue(it.id, it.description.length >= it.lead.length)
        }
        val ui = java.io.File("src/main/java/kg/forester/sg/ui/AddonsScreen.kt").readText()
        val card = ui.substring(ui.indexOf("private fun AddonCard("), ui.indexOf("private fun LoadPill("))
        assertTrue(card.contains("T(a.lead, 13.sp, C.Sub, modifier = Modifier.weight(1f), maxLines = 3)"))
        assertTrue("the card opens the sheet", card.contains("tapClickable(onClick = onOpen)"))
        val sheet = ui.substring(ui.indexOf("private fun AddonDetails("))
        assertTrue("the sheet has the whole text", sheet.contains("T(a.description, 15.sp)"))
    }
}
