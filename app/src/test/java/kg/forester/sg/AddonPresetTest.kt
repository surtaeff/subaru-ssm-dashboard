package kg.forester.sg

import kg.forester.sg.addons.AddonCatalog
import kg.forester.sg.addons.AddonNeeds
import kg.forester.sg.addons.CardOwners
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.Checked
import kg.forester.sg.data.MyBoard
import kg.forester.sg.data.PresetCheck

import kg.forester.sg.data.PresetLayout
import kg.forester.sg.data.RawPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Test 8: what a preset needs, an import that keeps the add-on cards, «Применить без них». */
class AddonPresetTest {
    private val reg = AddonCatalog.registry

    @Test fun builtInPresetsNameTheirAddons() {
        val all = PresetCheck.KEYS.flatMap { BuiltInPresets.of(it) }
        assertTrue(all.isNotEmpty())
        all.forEach { p ->
            val ids = p.tiles.map { it.id }
            val needs = AddonNeeds.of(reg, ids)
            ids.forEach { id -> reg.ownerOfCard(id)?.let { assertTrue("${p.id}: $id", it in needs) } }
            // and nothing a preset has not got
            needs.forEach { a -> assertTrue("${p.id}: $a", ids.any { reg.ownerOfCard(it) == a }) }
        }
        assertEquals(setOf(AddonCatalog.MOTION), AddonNeeds.of(reg, listOf("rpm", "gmeter", "incline")))
        assertEquals(setOf(AddonCatalog.PERF), AddonNeeds.of(reg, listOf("run", "peaks", "p_accel")))
        assertEquals(setOf(AddonCatalog.MAPS), AddonNeeds.of(reg, listOf("navcluster", "navmap")))
        assertEquals(setOf(AddonCatalog.MEDIA, AddonCatalog.MAPS), AddonNeeds.missing(reg, listOf("player", "navmap", "coolant"), emptySet()))
        assertEquals(emptySet<String>(), AddonNeeds.missing(reg, listOf("player"), setOf(AddonCatalog.MEDIA)))
    }

    @Test fun theDescriptionNamesTheCards() {
        val d = AddonNeeds.describe(reg, listOf("player", "navmap", "rpm"), setOf(AddonCatalog.MEDIA, AddonCatalog.MAPS)) { it.uppercase() }
        assertEquals(listOf("Медиа" to listOf("PLAYER"), "Карты" to listOf("NAVMAP")), d.map { (a, c) -> a.substringBefore(' ') to c })
    }

    @Test fun anImportKeepsTheAddonCards() {
        val raw = RawPreset(1, "myTiles", "Мой", "", false, "rpm:1:4::;player:1:8::;gmeter:1:4::", emptyMap(), emptyMap())
        val ok = PresetCheck.check(raw, emptyMap()) { true } as Checked.Ok
        assertEquals(listOf("rpm", "player", "gmeter"), ok.preset.tiles.map { it.id })
        assertTrue(ok.dropped.isEmpty())
        assertEquals(setOf(AddonCatalog.MEDIA, AddonCatalog.MOTION), AddonNeeds.of(reg, ok.preset.tiles.map { it.id }))
    }

    @Test fun appliedWithoutThemTheCardsAreKeptAndComeBack() {
        val raw = RawPreset(1, "myTiles", "Мой", "", false, "rpm:1:4::;player:1:8::", emptyMap(), emptyMap())
        val p = (PresetCheck.check(raw, emptyMap()) { true } as Checked.Ok).preset
        // «Применить без них»: written as it is
        val saved = PresetLayout.format(MyBoard, p.tiles, false)
        val list = MyBoard.parse(saved)
        assertTrue(list.first { it.id == "player" }.on)
        // drawn without it while media is off, with it once media is on
        assertTrue(CardOwners.hide(list) { CardOwners.allowed(reg, emptySet(), it) }.none { it.id == "player" && it.on })
        assertTrue(CardOwners.hide(list) { CardOwners.allowed(reg, setOf(AddonCatalog.MEDIA), it) }.first { it.id == "player" }.on)
    }
}
