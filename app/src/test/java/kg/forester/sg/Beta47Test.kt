package kg.forester.sg

import kg.forester.sg.data.KnockCell
import kg.forester.sg.data.KnockFile
import kg.forester.sg.data.KnockMap
import kg.forester.sg.data.KnockPull
import kg.forester.sg.service.KnockWatch
import kg.forester.sg.service.LogColumns
import kg.forester.sg.ssm.DeadValue
import kg.forester.sg.ssm.Ssm1Codes
import kg.forester.sg.ssm.Ssm1Map
import kg.forester.sg.ssm.SsmP1Defs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta47Test {
    private fun at(rpm: Int, load: Float) = KnockMap.indexOf(rpm, load)!!

    /** An owner, 2026-12-31: pulls at up to 3.32 g/rev were all in one row «2,4», no telling the cell of the timing table. */
    @Test
    fun theKnockMapGoesOnToFourGramsPerRev() {
        assertEquals(4.0f, KnockMap.LOAD.last(), 0f)
        val rows = listOf(2.5f, 2.9f, 3.32f, 3.7f, 4.4f).map { at(3200, it) / KnockMap.COLS }
        assertEquals(listOf(8, 9, 10, 11, 12), rows)
        // the rows below are where they were: the maps kept so far still read right
        assertEquals(listOf(0f, 0.6f, 0.8f, 1.0f, 1.2f, 1.4f, 1.7f, 2.0f, 2.4f), KnockMap.LOAD.take(KnockMap.OLD_TOP + 1))
        assertFalse(KnockMap().add(3200, 2.1f, -1f, false).high)
        assertTrue(KnockMap().add(3200, 3.3f, -1f, false).high)
    }

    @Test
    fun thePullsOfTheOldLastRowGoWhereTheJournalHasThem() {
        val row = KnockMap.OLD_TOP * KnockMap.COLS
        val col = at(3200, 0f)
        val old = KnockMap(1000L, mapOf(row + col to KnockCell(4, worstDeg = -3f), col to KnockCell(1, worstDeg = -1f), row + col + 1 to KnockCell(2, shift = 1, worstDeg = -2f)))
        val pulls = listOf(
            KnockPull(500L, 3200, 3.3f, -5f),   // before the map was started over
            KnockPull(2000L, 3200, 3.3f, -3f), KnockPull(3000L, 3300, 2.9f, -1.5f),
            KnockPull(4000L, 3250, 2.5f, -0.5f), KnockPull(5000L, 3250, 2.6f, -1f),
            KnockPull(6000L, 3700, 3.4f, -2f),  // its cell has pulls at a shift too
            KnockPull(7000L, 5200, 3.4f, -2f),  // the map left it out
        )
        val m = old.spread(pulls)
        assertEquals(KnockCell(1, worstDeg = -3f), m.cells[at(3200, 3.3f)])
        assertEquals(KnockCell(1, worstDeg = -1.5f), m.cells[at(3200, 2.9f)])
        assertEquals(KnockCell(2, worstDeg = -1f), m.cells[row + col])
        assertEquals(old.cells[col], m.cells[col])
        assertEquals(old.cells[row + col + 1], m.cells[row + col + 1])
        assertNull(m.cells[at(5200, 3.4f)])
        assertEquals(old.total, m.total); assertEquals(old.worstDeg, m.worstDeg)
        // the whole cell moved: nothing is left behind; no journal: nothing changes
        val one = KnockMap(0L, mapOf(row + col to KnockCell(1, worstDeg = -3f)))
        assertEquals(setOf(at(3200, 3.3f)), one.spread(listOf(KnockPull(1L, 3200, 3.3f, -3f))).cells.keys)
        assertEquals(old, old.spread(emptyList()))
    }

    /** The same owner: two pulls at 0.25 g/rev and 4400 rpm, a vacuum of 0.73 bar: «a false signal of the sensor?» */
    @Test
    fun aPullInADeepVacuumIsNoise() {
        assertTrue(KnockMap.noise(4400, 0.25f)); assertTrue(KnockMap.noise(2500, 0.7f))
        assertFalse(KnockMap.noise(4400, 0.5f)); assertFalse(KnockMap.noise(2500, 0.8f))
        val head = "time,duration_s,max_pull_deg,rpm,load_g_rev,throttle_pct,speed_kmh,coolant_c,timing_deg"
        val file = listOf(head, "2026-12-30 10:00:00,0.4,-1.30,4400,0.25,3.50,80,94,30.00", "2026-12-30 10:01:00,0.4,-1.00,4400,0.55,20.00,80,94,30.00")
        assertEquals(listOf(0.55f), KnockFile.pulls(file).map { it.load })
        // and one that is on the map already leaves it, by the journal
        val old = KnockMap(0L, mapOf(at(4400, 0.25f) to KnockCell(2, worstDeg = -1.3f)))
        val m = old.spread(KnockFile.pulls(file, faint = true))
        assertEquals(mapOf(at(4400, 0.55f) to KnockCell(1, worstDeg = -1f)), m.cells)
        assertEquals(old, old.spread(KnockFile.pulls(file)))
    }

    @Test
    fun theOldMapIsSpreadOnce() {
        val row = KnockMap.OLD_TOP * KnockMap.COLS
        val old = """{"since":5,"cells":[[$row,2,0,-1.5]]}"""
        assertTrue(KnockMap.toSpread(old))
        assertFalse(KnockMap.toSpread(KnockMap.fromJson(old).toJson()))
        assertFalse(KnockMap.toSpread("""{"since":5,"cells":[]}"""))
        assertFalse(KnockMap.toSpread(""))
    }

    /** The journal of pulls opened in the log viewer had «max_pull_deg» and «load_g_rev» for names. */
    @Test
    fun everyColumnOfThePullJournalHasAName() {
        val regular = LogColumns.all.map { it.key }.toSet()
        val named = KnockWatch.COLUMNS - "time"
        assertEquals(emptyList<String>(), named.filter { it !in regular && it !in KnockFile.TITLES })
        assertEquals("Откат" to "°", KnockFile.TITLES["max_pull_deg"])
        assertTrue(KnockFile.TITLES.keys.all { it in named })
    }

    /**
     * A GF8 with an A30113, rides of 2026-12-30/31: 45–60 % under boost in one, 0 % all through the next with the timing 10°
     * lower. The unit had let the valve go, and the app hid that: «—» on the card, an empty column in the log.
     */
    @Test
    fun anOldUnitsWastegateAtZeroUnderBoostIsShown() {
        val old = DeadValue()
        val other = DeadValue()
        repeat(400) { i ->
            val rpm = if (i % 60 < 20) 750 else 3500
            assertEquals(0f, old.feed(0f, rpm, i * 1000L, busy = i % 60 >= 20, known = true))
            other.feed(0f, rpm, i * 1000L, busy = i % 60 >= 20)
        }
        // for the log: it did stand still
        assertTrue(old.dead)
        // a byte that newer ROMs answer for and never fill stays «—»
        assertNull(other.feed(0f, 3500, 400_000L, busy = true))
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue(guard.substringAfter("wastegatePct = alive(").substringBefore("\n").contains("known = Repo.ssm1.value != null"))
    }

    private val old = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())

    /** A car with an A30113, 2026-12-31: the pressure sensor unplugged, 45 by the lamp, and bit 5 came up at 0x61 and 0x68. */
    @Test
    fun theCodesOfAnA301xxComeOutOfItsMemory() {
        for (id in listOf("A30113", "A30117")) {
            val rom = old.find(id)!!.rom
            assertEquals(setOf("45"), rom.seen)
            assertEquals((0x5F..0x64) + (0x66..0x6B), Ssm1Codes.addresses(rom))
            val clean = (0..0xFF).associateWith { 0 as Int? }
            fun codes(vararg x: Pair<Int, Int>) = Ssm1Codes.of(old, rom, clean + x)!!.map { Triple(it.code, it.now, it.stored) }
            assertEquals(emptyList<Any>(), codes())
            assertEquals(listOf(Triple("45", true, true)), codes(0x61 to 0x10, 0x68 to 0x10))
            assertEquals(listOf(Triple("45", false, true)), codes(0x68 to 0x10))
            // as on the 7234xx, the bytes after it: not seen on a car yet
            assertEquals(listOf(Triple("21", true, true), Triple("23", false, true), Triple("11", false, true)), codes(0x62 to 0x01, 0x69 to 0x05, 0x6A to 0x01))
            // a unit alike that has nothing there answers 0x3A to each: not 42, 44, 45 and 49 at once
            assertNull(Ssm1Codes.of(old, rom, clean + rom.dc.flatMap { listOf(it.cur!!, it.mem!!) }.associateWith { 0x3A }))
            assertNull(Ssm1Codes.of(old, rom, clean + (0x62 to null)))
        }
    }

    @Test
    fun aBitTheTableHasNoCodeForIsTold() {
        val rom = old.find("A30113")!!.rom
        val clean = (0..0xFF).associateWith { 0 as Int? }
        assertEquals(emptyList<String>(), Ssm1Codes.strange(rom, clean + (0x61 to 0x10) + (0x68 to 0x10)))
        assertEquals(listOf("0060 bit 2+3", "006A bit 8"), Ssm1Codes.strange(rom, clean + (0x60 to 0x06) + (0x6A to 0x81) + (0x65 to 0x3A)))
        // the units with a published table are as they were
        val legacy = old.find("723425")!!.rom
        assertNull(legacy.seen)
        assertEquals((0x1346..0x134B).toList(), Ssm1Codes.addresses(legacy))
        val hits = Ssm1Codes.of(old, legacy, mapOf(0x1347 to 0x04, 0x134A to 0x04))!!
        assertEquals(listOf("23" to true), hits.map { it.code to (it.now && it.stored) })
        assertTrue(hits.single().plain)
        assertNull(Ssm1Codes.of(old, old.find("744014")!!.rom, clean))
    }

    /** The first page of a 7440xx has none of its values, and the map was of that page. */
    @Test
    fun theMapIsOfThePageTheUnitKeepsItsValuesIn() {
        fun page(id: String) = Ssm1Map.page(old.find(id)!!.rom.mbs.values)
        assertEquals(0..0xFF, page("A30113"))
        assertEquals(0x1300..0x13FF, page("744014"))
        assertEquals(0x1400..0x14FF, page("723600"))
        assertEquals(0..0xFF, Ssm1Map.page(emptyList()))
        val asked = ArrayList<Int>()
        val m = kotlinx.coroutines.runBlocking { Ssm1Map.take(0x1300..0x13FF, {}) { a -> asked += a; a.map { 1 } } }!!
        assertEquals((0x1300..0x13FF).toList(), asked)
        assertTrue(Ssm1Map.lines(m).first().startsWith("1300: 01"))
    }
}
