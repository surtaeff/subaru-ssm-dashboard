package kg.forester.sg

import kg.forester.sg.service.LogColumns
import kg.forester.sg.ssm.SsmP1Defs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** beta45: what a recording of a pre-1999 unit has in it. */
class Beta45LogTest {
    private val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
    private fun params(rom: String) = base.blocks(base.find(rom)!!.rom).map { (mb, addr) -> SsmP1Defs.param(mb, addr) }
    private val regular = LogColumns.all.map { it.key }.toSet()
    private fun extras(rom: String, ticked: Set<String> = emptySet(), on: Set<String> = regular) =
        LogColumns.extras(SsmP1Defs.logged(params(rom), ticked), emptyMap(), emptySet(), ticked, on).map { it.id }.toSet()

    /** An A30113's ride with all the log's columns on: rpm, speed, coolant, volts, injection, trim, timing, wastegate and no more. */
    @Test fun whatTheCardsShowIsInTheLogUnticked() {
        assertEquals(setOf("SSM1_MB_QA", "SSM1_MB_THV", "SSM1_MB_O2_R", "SSM1_MB_RTRDRAW"), extras("A30113"))
    }

    /** Everything ticked on «Датчики»: the engine speed and the rest of the regular columns are not written twice. */
    @Test fun aTickedBlockIsNoTwinOfAColumn() {
        val all = params("A30113").map { it.id }.toSet()
        val got = extras("A30113", all)
        assertEquals(emptySet<String>(), got.filter { SsmP1Defs.column(it) != null }.toSet())
        assertEquals(true, got.containsAll(listOf("SSM1_MB_ISC", "SSM1_MB_O2_Rmin", "SSM1_MB_O2_Rmax", "SSM1_MB_THV")))
        // the column switched off: the ticked one is written
        assertEquals(true, "SSM1_MB_EREV" in extras("A30113", all, regular - "rpm"))
        // the SVX's two banks aren't their mean
        assertNull(SsmP1Defs.column("SSM1_MB_ALPHA_L_SVX"))
        assertNull(SsmP1Defs.column("P8"))
    }

    /** An A301xx gives its two pressures, their scale unknown: on «Датчики» as bytes, in the log when ticked, never as a boost. */
    @Test fun thePressuresAreRawBytes() {
        val p = params("A30113").associateBy { it.id }
        assertEquals(0x20, p.getValue("SSM1_MB_MAPRAW").addr)
        assertEquals(0x1F, p.getValue("SSM1_MB_BARORAW").addr)
        assertEquals("", p.getValue("SSM1_MB_MAPRAW").units)
        assertEquals(true, "SSM1_MB_MAPRAW" in extras("A30113", setOf("SSM1_MB_MAPRAW")))
        assertEquals(false, "SSM1_MB_MAPRAW" in extras("A30113"))
        val s = SsmP1Defs.snapshot(mapOf("MB_MAPRAW" to 101.0, "MB_BARORAW" to 100.0, "MB_EREV" to 800.0), 0L)
        assertNull(s.mapKpa); assertNull(s.boostKpa); assertNull(s.atmKpa)
        assertEquals(false, params("744014").any { "MAPRAW" in it.id })
    }

    /** The viewer had such a column under its raw header, in «Прочее». */
    @Test fun theViewerKnowsTheBlocksByName() {
        for (rom in listOf("A30113", "723425")) for (p in params(rom)) {
            val head = "${p.id} ${p.nameEn} ${p.units}".trim().replace(',', ' ')
            assertEquals(head, Triple(p.id, p.name, p.units), SsmP1Defs.ofHeader(head))
        }
        assertEquals("Датчик дросселя (напряжение)", SsmP1Defs.ofHeader("SSM1_MB_THV Throttle sensor В")!!.second)
        assertNull(SsmP1Defs.ofHeader("rpm"))
        assertNull(SsmP1Defs.ofHeader("P12 Engine Airflow g/s"))
    }
}
