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
        assertEquals(setOf("SSM1_MB_QARAW", "SSM1_MB_THV", "SSM1_MB_O2_R_JECS", "SSM1_MB_RTRDRAW"), extras("A30113"))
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
