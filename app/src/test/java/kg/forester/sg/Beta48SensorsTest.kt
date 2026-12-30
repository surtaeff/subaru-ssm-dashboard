package kg.forester.sg

import kg.forester.sg.ssm.RomRaider
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import kg.forester.sg.ui.sensorIn
import kg.forester.sg.ui.sensorKinds
import kg.forester.sg.ui.sensorLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** «Датчики»: a dense list on the left, a table or a board of tiles on the right. */
class Beta48SensorsTest {
    private fun param(id: String, kind: RrParam.Kind = RrParam.Kind.STD, target: Int = 1, desc: String = "") =
        RrParam(id, kind, target, id, id, desc, 0x10, 1, -1, "", "0.00", "", RrExpr.parse("x"), emptyList(), emptyMap())

    private val engine = param("P8")
    private val gearbox = param("P30", target = 2)
    private val switch = param("S20", RrParam.Kind.SWITCH)
    private val ext = param("E33", RrParam.Kind.EXT)

    @Test fun onlyTheFiltersWithSomethingUnderThemTakeRoom() {
        assertEquals(listOf("all", "ecu"), sensorKinds(listOf(engine), "all"))
        assertEquals(listOf("all", "ecu", "tcu", "sw", "ext"), sensorKinds(listOf(engine, gearbox, switch, ext), "all"))
        assertEquals("no link yet", listOf("all"), sensorKinds(emptyList(), "all"))
        assertEquals("the chosen one stays, or there is no way back from it", listOf("all", "ecu", "own"), sensorKinds(listOf(engine), "own"))
        assertEquals(listOf("all", "ecu", "own"), sensorKinds(listOf(engine, param("C1", desc = "свой адрес")), "all"))
    }

    @Test fun aFilterTakesItsOwn() {
        assertTrue(sensorIn("ecu", engine) && sensorIn("ecu", ext))
        assertFalse(sensorIn("ecu", gearbox) || sensorIn("ecu", switch))
        assertTrue(sensorIn("tcu", gearbox) && sensorIn("sw", switch) && sensorIn("ext", ext) && sensorIn("all", switch))
        // every parameter of the base is under one of the filters besides «Все»
        val base = RomRaider.parseBase(File("src/main/assets/romraider_ssm.json").readText()).first
        assertTrue(base.all { p -> listOf("ecu", "tcu", "sw").any { sensorIn(it, p) } })
    }

    @Test fun theBarStandsBetweenTheLowestAndTheHighest() {
        assertEquals(0.25f, sensorLevel(10.0, 15.0, 30.0)!!, 1e-4f)
        assertEquals(1f, sensorLevel(10.0, 30.0, 30.0)!!, 0f)
        assertEquals("a reading ahead of its mark", 1f, sensorLevel(10.0, 31.0, 30.0)!!, 0f)
        assertNull("nothing moved yet", sensorLevel(10.0, 10.0, 10.0))
        assertNull(sensorLevel(10.0, Double.NaN, 30.0))
        assertNull(sensorLevel(null, 5.0, null))
    }
}
