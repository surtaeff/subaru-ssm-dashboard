package kg.forester.sg

import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.SsmClient
import kg.forester.sg.ssm.SsmTransport
import kg.forester.sg.ssm.TcuAdjust
import kg.forester.sg.ssm.TcuReset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Поправки АКПП»: FreeSSM's adjustments of the transmission read, changed by a step and written, each byte checked. */
class Beta50AdjustTest {
    /** A unit at [at]: answers reads from [mem]; takes a write unless its address is in [deaf], keeps it unless in [forgets]. */
    private class Gearbox(val at: Int, vararg values: Pair<Int, Int>) : SsmTransport {
        override val name = "fake"
        override val isCan = false
        val mem = hashMapOf(*values)
        val writes = ArrayList<Pair<Int, Int>>()
        val deaf = HashSet<Int>()
        val forgets = HashSet<Int>()
        override fun exchange(dest: Int, body: ByteArray): ByteArray? {
            if (dest != at) return null
            fun addr(i: Int) = ((body[i].toInt() and 0xFF) shl 16) or ((body[i + 1].toInt() and 0xFF) shl 8) or (body[i + 2].toInt() and 0xFF)
            return when (body[0]) {
                0xA8.toByte() -> byteArrayOf(0xE8.toByte()) + ByteArray((body.size - 2) / 3) { (mem[addr(2 + it * 3)] ?: 0).toByte() }
                0xB8.toByte() -> {
                    val v = body[4].toInt() and 0xFF
                    writes += addr(1) to v
                    if (addr(1) in deaf) return null
                    if (addr(1) !in forgets) mem[addr(1)] = v
                    byteArrayOf(0xF8.toByte(), v.toByte())
                }
                else -> null
            }
        }
        override fun close() {}
    }

    private fun init(vararg bits: Pair<Int, Int>): EcuInit {
        val caps = ByteArray(48)
        for ((i, bit) in bits) caps[i - 8] = (caps[i - 8].toInt() or (1 shl bit)).toByte()
        return EcuInit("A01B00", "D3A0C04007", caps)
    }

    private val line = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x72 }
    private val brake = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x7A }
    private val slope = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x81 }
    private val centre = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x82 }
    private val awd = TcuReset.ADJUSTMENTS.first { it.addrLow == 0x171 }

    /** FreeSSM's own formulas: *-100 %, *-100/50 kgf, *1 %, s16/50 Nm. */
    @Test fun theValuesAreShownAsFreeSsmCountsThem() {
        assertEquals("0 %", TcuAdjust.shown(line, 100)); assertEquals("+5 %", TcuAdjust.shown(line, 105)); assertEquals("−10 %", TcuAdjust.shown(line, 90))
        fun pressure(raw: Int) = TcuAdjust.shown(brake, raw).substringBefore(' ').replace(',', '.')
        assertEquals("+0.10", pressure(105)); assertEquals("−0.20", pressure(90)); assertEquals("0.00", pressure(100))
        assertEquals("100 %", TcuAdjust.shown(centre, 100))
        assertEquals("+2 Н·м", TcuAdjust.shown(awd, 100)); assertEquals("−2 Н·м", TcuAdjust.shown(awd, 65436)); assertEquals("0 Н·м", TcuAdjust.shown(awd, 0))
        assertEquals("разрешено", TcuAdjust.shown(slope, 0)); assertEquals("отключено", TcuAdjust.shown(slope, 1))
    }

    @Test fun aStepNeverLeavesTheRange() {
        assertEquals(101, TcuAdjust.moved(line, 100, 1)); assertEquals(99, TcuAdjust.moved(line, 100, -1))
        assertEquals(110, TcuAdjust.moved(line, 110, 1)); assertEquals(90, TcuAdjust.moved(line, 90, -1))
        assertEquals("a newton metre at a time", 50, TcuAdjust.moved(awd, 0, 1)); assertEquals(65486, TcuAdjust.moved(awd, 0, -1))
        for (a in TcuReset.ADJUSTMENTS) for (by in listOf(1, -1)) {
            var v = a.rawDefault
            repeat(300) { v = TcuAdjust.moved(a, v, by); assertTrue("${a.title}: $v", a.inRange(v)) }
            assertEquals("${a.title}: the end is the end", v, TcuAdjust.moved(a, v, by))
        }
    }

    @Test fun everyOneHasItsOwnNameInRussian() {
        val names = TcuReset.ADJUSTMENTS.map { TcuAdjust.name(it) }
        assertEquals(names.size, names.toSet().size)
        assertEquals("Линейное давление", TcuAdjust.name(line))
        assertTrue(TcuAdjust.name(brake), "1→2" in TcuAdjust.name(brake))
        for (n in names) assertTrue(n, n.any { it in 'а'..'я' })
    }

    @Test fun onlyWhatWasChangedIsWritten() {
        val u = Gearbox(SsmClient.TCU, 0x72 to 100, 0x81 to 0, 0x171 to 0, 0x170 to 0)
        val adj = listOf(line, slope, awd)
        val out = TcuAdjust.write(SsmClient(u), adj, intArrayOf(100, 0, 0), intArrayOf(104, 0, 65436), SsmClient.TCU)
        assertEquals(listOf(0x72 to 104, 0x171 to 0x9C, 0x170 to 0xFF), u.writes)
        assertNull(out.refused)
        assertArrayEquals(intArrayOf(104, 0, 65436), out.now)
        assertTrue(out.done(intArrayOf(104, 0, 65436)))
    }

    /** A unit that runs both the engine and the gearbox is asked at the engine's address. */
    @Test fun aSharedUnitIsAskedAtTheEnginesAddress() {
        val u = Gearbox(SsmClient.ECU, 0x72 to 97)
        val c = SsmClient(u)
        assertArrayEquals(intArrayOf(97), TcuReset.readAdjustments(c, listOf(line), dest = SsmClient.ECU))
        assertNull("nobody at 0x18", TcuReset.readAdjustments(c, listOf(line)))
        assertTrue(TcuAdjust.write(c, listOf(line), intArrayOf(97), intArrayOf(100), SsmClient.ECU).done(intArrayOf(100)))
        assertEquals(100, u.mem[0x72])
    }

    @Test fun aRefusedWriteStopsThereAndTellsWhatTheUnitHolds() {
        val u = Gearbox(SsmClient.TCU, 0x72 to 100, 0x79 to 100).also { it.deaf += 0x72 }
        val adj = listOf(line, TcuReset.ADJUSTMENTS.first { it.addrLow == 0x79 })
        val out = TcuAdjust.write(SsmClient(u), adj, intArrayOf(100, 100), intArrayOf(103, 103), SsmClient.TCU)
        assertEquals(line, out.refused)
        assertEquals("nothing after it", listOf(0x72), u.writes.map { it.first }.distinct())
        assertArrayEquals("what it holds is read all the same", intArrayOf(100, 100), out.now)
        assertTrue(!out.done(intArrayOf(103, 103)))
        // it says yes and keeps the old one
        val f = Gearbox(SsmClient.TCU, 0x72 to 100).also { it.forgets += 0x72 }
        val kept = TcuAdjust.write(SsmClient(f), listOf(line), intArrayOf(100), intArrayOf(103), SsmClient.TCU)
        assertNull(kept.refused); assertTrue(!kept.done(intArrayOf(103)))
    }

    @Test fun nothingOutOfItsRangeIsEverSent() {
        val u = Gearbox(SsmClient.TCU, 0x72 to 100)
        val out = TcuAdjust.write(SsmClient(u), listOf(line), intArrayOf(100), intArrayOf(140), SsmClient.TCU)
        assertEquals(emptyList<Any>(), u.writes)
        assertTrue(!out.done(intArrayOf(140)))
        // and a unit whose bytes are no adjustments at all is left alone
        assertTrue(TcuAdjust.sane(listOf(line, slope), intArrayOf(100, 0)))
        assertTrue(TcuAdjust.sane(listOf(slope), intArrayOf(1)))
        assertTrue(!TcuAdjust.sane(listOf(awd), intArrayOf(3000)))
        assertTrue(!TcuAdjust.sane(listOf(line, slope), intArrayOf(0, 0)))
        assertTrue(!TcuAdjust.sane(listOf(line), intArrayOf(255)))
        assertTrue("none listed", !TcuAdjust.sane(emptyList(), IntArray(0)))
    }

    /** An EJ202 left by JDMScan, which keeps to no range, at +32 % of line pressure, its slope control never set (2026-12-31). */
    @Test fun whatAnotherProgramLeftOutOfRangeCanBePutBack() {
        val adj = listOf(line, brake, slope)
        val old = intArrayOf(132, 100, 255)
        assertTrue("still the adjustments", TcuAdjust.sane(adj, old))
        assertEquals("+32 %", TcuAdjust.shown(line, 132)); assertEquals("не задано", TcuAdjust.shown(slope, 255))
        // a step brings it into the range, whichever way
        assertEquals(110, TcuAdjust.moved(line, 132, -1)); assertEquals(110, TcuAdjust.moved(line, 132, 1)); assertEquals(90, TcuAdjust.moved(line, 60, -1))
        assertTrue(slope.inRange(TcuAdjust.moved(slope, 255, 1)))
        // the one left as it was doesn't stop the write of another
        val u = Gearbox(SsmClient.ECU, 0x72 to 132, 0x7A to 100, 0x81 to 255)
        val to = intArrayOf(100, 100, 255)
        val out = TcuAdjust.write(SsmClient(u), adj, old, to, SsmClient.ECU)
        assertEquals(listOf(0x72 to 100), u.writes)
        assertTrue(out.done(to))
    }

    @Test fun offeredOnlyToAUnitThatListsThemAndACarThatStands() {
        val own = init(33 to 0)
        val ok = TcuReset.Line(tcu = own, rpm = 0, speedKmh = 0, range = "P/N")
        assertNull(TcuAdjust.block(ok, own))
        assertNotNull(TcuAdjust.block(ok, null))
        assertNotNull(TcuAdjust.block(ok.copy(rpm = 700), own))
        assertNotNull(TcuAdjust.block(ok.copy(speedKmh = 5), own))
        assertNotNull(TcuAdjust.block(ok.copy(range = "D"), own))
        assertNotNull(TcuAdjust.block(ok.copy(connected = false), own))
        assertNotNull(TcuAdjust.block(ok.copy(demo = true), own))
        assertTrue("not about the reset", "сброс" !in TcuAdjust.block(ok.copy(elm = true), own)!!)
        // the engine unit that runs the gearbox: offered, the reset is not
        assertNull(TcuAdjust.block(ok.copy(tcu = null, inEngine = true), own))
        assertEquals(own, TcuAdjust.unit(ok.copy(tcu = null, inEngine = true), own))
        assertEquals(own, TcuAdjust.unit(ok, init()))
    }
}
