package kg.forester.sg

import kg.forester.sg.data.BoardPreset
import kg.forester.sg.data.Boards
import kg.forester.sg.data.BuiltInPresets
import kg.forester.sg.data.CarFacts
import kg.forester.sg.data.Need
import kg.forester.sg.data.PRESET_GROUPS
import kg.forester.sg.data.PresetAdapt
import kg.forester.sg.data.PresetFit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The catalogue of ready presets as the window shows it: a line for each, the new ones, and who they are for. */
class PresetCatalogTest {
    private fun p(id: String) = BuiltInPresets.all.first { it.id == id }
    private fun why(p: BoardPreset, f: CarFacts) = PresetFit.why(p, f, PresetAdapt.adapt(p, f))

    private val ej20t = CarFacts(turbo = true)
    private val ej25na = CarFacts(turbo = false)
    private val ee20 = CarFacts(turbo = true, diesel = true)

    @Test fun idsOnce() {
        assertEquals(BuiltInPresets.all.size, BuiltInPresets.all.map { it.id }.toSet().size)
    }

    @Test fun everyOneHasItsLine() {
        BuiltInPresets.all.forEach { p ->
            assertTrue("${p.id}: no line", p.short.isNotBlank())
            assertTrue("${p.id}: «${p.short}» is ${p.short.length}", p.short.length <= BoardPreset.SHORT_MAX)
            assertFalse("${p.id}: one line", '\n' in p.short)
        }
    }

    @Test fun twentyNew() {
        val new = BuiltInPresets.all.filter { it.since == 20 }
        assertEquals(20, new.size)
        assertEquals(mapOf("myTiles" to 9, "homeTiles" to 5, "driveTiles" to 3, "tcuTiles" to 2, "fuelTiles" to 1),
            new.groupingBy { it.board }.eachCount())
        new.forEach { assertTrue(it.id, it.group.isEmpty() || it.group in PRESET_GROUPS) }
    }

    @Test fun theOnesOfBeta23() {
        assertEquals(setOf("myTiles/meters", "myTiles/ledmeters", "myTiles/nightroad", "homeTiles/nightroad"),
            BuiltInPresets.all.filter { it.since == 23 }.map { it.id }.toSet())
    }

    @Test fun theOldOnesKeptTheirIds() {
        listOf(
            "homeTiles/simple", "homeTiles/diag", "myTiles/everyday", "myTiles/blueled", "myTiles/p_brake", "driveTiles/mixture",
            "tcuTiles/factory", "tcuTiles/diag", "fuelTiles/history",
        ).forEach { assertNotNull(it, BuiltInPresets.all.firstOrNull { p -> p.id == it }) }
        assertEquals(0, BuiltInPresets.all.count { it.since !in setOf(0, 20, 23) })
    }

    @Test fun gridRowsAddUp() {
        for (p in BuiltInPresets.all.filter { !it.free && it.board != "homeTiles" }) {
            val b = Boards.byKey(p.board)
            listOfNotNull(p.tiles, p.small).forEach { tiles ->
                b.rows(tiles).forEachIndexed { i, r -> assertEquals("${p.id}: row $i", 12, r.sumOf { it.span }) }
            }
        }
    }

    @Test fun cardsAreOnTheirBoard() {
        for (p in BuiltInPresets.all) {
            val known = Boards.byKey(p.board).defaults.map { it.id }.toSet()
            (p.tiles + p.small.orEmpty()).forEach { t ->
                assertTrue("${p.id}: ${t.id}", t.id in known || t.id.startsWith("@") || t.id.startsWith("rr:") || t.id in p.reserve)
            }
        }
    }

    @Test fun theDenseOnesAreForParking() {
        listOf("myTiles/ice", "myTiles/blueled", "myTiles/diag", "myTiles/carbon", "homeTiles/diag", "tcuTiles/diag").forEach {
            assertTrue(it, p(it).parkedOnly)
        }
        assertFalse(p("myTiles/everyday").parkedOnly)
        assertFalse(p("homeTiles/simple").parkedOnly)
    }

    @Test fun atmoOnlyWithoutATurbine() {
        listOf("myTiles/na", "homeTiles/na", "driveTiles/na").forEach { id ->
            assertNull("$id on an atmo", why(p(id), ej25na))
            assertEquals("$id on a turbo", PresetFit.needText(Need.NA), why(p(id), ej20t))
        }
        // and the turbo ones the other way round
        assertNotNull(why(p("myTiles/turbo"), ej25na))
        assertNull(why(p("myTiles/turbo"), ej20t))
    }

    @Test fun theDieselOnlyOnTheEE20() {
        val d = p("myTiles/diesel")
        assertEquals(PresetFit.needText(Need.DIESEL), why(d, ej20t))
        assertEquals(PresetFit.needText(Need.DIESEL), why(d, ej25na))
        assertNull(why(d, ee20))
        assertNotNull("not over OBD-II", why(d, ee20.copy(obd = true)))
        // its four parameters of the ECU go to the «Датчик» cards, and those are polled
        assertEquals(listOf("rr:P165", "rr:P192", "rr:P189", "rr:P206"), (1..4).map { d.extras["slot$it"] })
    }

    @Test fun theLpgOneFallsBackToMafWithoutTheSensor() {
        val lpg = p("myTiles/lpg")
        val plain = PresetAdapt.adapt(lpg, ej25na)
        assertTrue(plain.tiles.any { it.id == "maf" })
        val withBox = PresetAdapt.adapt(lpg, ej25na.copy(roles = mapOf("lpgT" to "box_3")))
        assertTrue(withBox.tiles.any { it.id == "box_3" })
        assertFalse(withBox.tiles.any { it.id == "maf" })
    }

    @Test fun aReasonFromElsewhere() {
        try {
            PresetFit.extra = { if (it.id == "myTiles/everyday") "Модуль выключен" else null }
            assertEquals("Модуль выключен", why(p("myTiles/everyday"), ej20t))
            assertNull(why(p("myTiles/trip"), ej20t))
        } finally {
            PresetFit.extra = null
        }
    }
}
