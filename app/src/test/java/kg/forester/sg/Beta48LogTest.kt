package kg.forester.sg

import kg.forester.sg.data.emptyCells
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.DynoPoll
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.LogRow
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuParams
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.RomFacts
import kg.forester.sg.ssm.RrExpr
import kg.forester.sg.ssm.RrParam
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.BitSet

/** A pull on the dyno in the log: every fast frame a row of what it read, and the two warnings that can't wait for a full read. */
class Beta48LogTest {
    private val base = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.SPEED, EcuParams.THROTTLE, EcuParams.PEDAL, EcuParams.MAP)
    private val wide = intArrayOf(EcuParams.AF_SENSOR, EcuParams.TIMING, EcuParams.MAF_H, EcuParams.MAF_L, EcuParams.INJ_PW, EcuParams.KNOCK)

    @Test fun aStreamAlsoCarriesWhatAPullIsLookedThroughFor() {
        val all = EcuParams.pollAddresses
        assertArrayEquals(base + wide, DynoPoll.shortList(all, emptySet(), 64, wide = true))
        assertArrayEquals("a plain request pays four times as much a byte", base, DynoPoll.shortList(all, emptySet(), 64))
        // the ROM's own FBKC and pressure come first, a byte the ECU doesn't answer never
        assertArrayEquals(base + intArrayOf(0x20A, 0x20B) + wide.filter { it != EcuParams.TIMING }, DynoPoll.shortList(all, setOf(EcuParams.TIMING), 64, intArrayOf(0x20A, 0x20B), wide = true))
        // half an airflow is none: with one place left the next single byte takes it
        assertArrayEquals(base + intArrayOf(EcuParams.AF_SENSOR, EcuParams.TIMING, EcuParams.INJ_PW), DynoPoll.shortList(all, emptySet(), 9, wide = true))
    }

    private val full = EcuSnapshot(timeMs = 1000, rpm = 2500, speedKmh = 60, throttlePct = 30f, pedalPct = 30f, coolantC = 88, intakeC = 21, mapKpa = 95f, atmKpa = 95f,
        mafGs = 30f, timingDeg = 30f, injPwMs = 3f, lambda = 1f, wastegatePct = 40f, knockDeg = 0f, batteryV = 14.1f)
    private val short = EcuSnapshot(timeMs = 7000, rpm = 5000, speedKmh = 118, throttlePct = 100f, pedalPct = 100f, mapKpa = 215f, mafGs = 200f, timingDeg = 12f,
        injPwMs = 14f, lambda = 0.75f, knockDeg = -1.4f)

    @Test fun aMergedFrameHasItsOwnMixtureTimingAndAir() {
        val m = DynoPoll.merge(full, short)
        assertEquals(200f, m.mafGs!!, 0f); assertEquals(12f, m.timingDeg!!, 0f); assertEquals(14f, m.injPwMs!!, 0f); assertEquals(0.75f, m.lambda!!, 0f)
        assertEquals(-1.4f, m.knockDeg!!, 0f)
        assertEquals("the rest as last read", 88, m.coolantC)
        // a short list without them (a plain request) leaves the full read's
        assertEquals(30f, DynoPoll.merge(full, short.copy(mafGs = null)).mafGs!!, 0f)
    }

    @Test fun whatAFrameReadIsFreshAndNothingElse() {
        val ids = DynoPoll.freshIds(short, null, null, ownMap = false, ownKnock = false)
        assertEquals(setOf("rpm", "speed", "throttle", "pedal", "map", "boost", "gaugeKpa", "maf", "load", "inj", "injDuty", "timing", "afr", "knock"), ids)
        // a ROM with an FBKC that didn't come: the byte 0x22 alone is not the live pull
        assertFalse("knock" in DynoPoll.freshIds(short, null, null, ownMap = false))
        // the driver's own address for the airflow and the mixture is shown in place of the bytes, and was not read here
        val own = DynoPoll.freshIds(short, null, null, ownMap = false, own = setOf("maf", "afr"))
        assertTrue("maf" !in own && "load" !in own && "afr" !in own && "timing" in own)
    }

    private fun ext(id: String, addr: Int, len: Int = 1, units: String = "") = RrParam(id, RrParam.Kind.STD, 1, id, id, "", addr, len, -1, units, "0.00",
        if (len == 4) "float" else "", RrExpr.parse("x"), emptyList(), emptyMap())

    /** «Итоговая базовая топливоподача» ticked on «Датчики»: in the log of a pull beside the mixture measured, to tell a late sensor from a late ECU. */
    @Test fun theMixtureAskedForAndTheRearWidebandAreFreshWhenTheyCame() {
        val fbkc = ext("E39", 0x100, 4); val rear = ext("P15", 0x18, 2); val asked = ext("E123", 0x200, 4)
        val r = EngineGuard.FastRoles(fbkc, null, rear, asked, setOf("fbkc", "rearO2", "afrTarget"))
        assertEquals(listOf(fbkc, rear, asked), r.all)
        val got = r.fresh(short, r.all)
        assertTrue(got.toString(), got.containsAll(setOf("rr:E39", "rr:P15", "rr:E123", "rearO2", "afrExt", "knock", "fbkc", "afr")))
        val none = r.fresh(short, emptyList())
        assertTrue(none.toString(), none.none { it.startsWith("rr:") || it == "rearO2" || it == "afrExt" || it == "knock" || it == "fbkc" })
    }

    private fun cells(fresh: Set<String>): Map<String, String> {
        val cols = LogColumns.all
        val row = LogRow(DynoPoll.merge(full, short), null, 9.9, null, GuardState(iam = 1f, fbkc = -1.4f, flkc = -0.7f, targetBoostKpa = 120f), elapsedMs = 0L)
        return cols.map { it.key }.zip(LogColumns.pullCells(cols, row, fresh)).toMap()
    }

    @Test fun aFastRowOfTheLogHasWhatWasRead() {
        val c = cells(DynoPoll.freshIds(short, "E39", null, ownMap = false))
        assertEquals("5000", c["rpm"]); assertEquals("118", c["speed_kmh"]); assertEquals("200.00", c["maf_gs"]); assertEquals("2.400", c["load_grev"])
        assertEquals("12.00", c["timing_deg"]); assertEquals("-1.40", c["fbkc_deg"]); assertEquals("1.200", c["boost_bar"])
        assertTrue(c["afr"]!!.isNotEmpty() && c["inj_pw_ms"] == "14.00" && c["inj_duty_pct"]!!.isNotEmpty())
        // what moves slowly goes on
        assertEquals("88", c["coolant_c"]); assertEquals("21", c["intake_c"]); assertEquals("1.000", c["iam"])
        // what moves quickly and was not read is empty, not the number of seconds ago
        for (k in listOf("wgdc_pct", "target_boost_kpa", "boost_error_kpa", "flkc_deg", "af_corr_pct", "avcs_deg", "fuel_lh")) assertEquals(k, "", c[k])
    }

    @Test fun aNarrowFrameLeavesTheRestEmpty() {
        val c = cells(setOf("rpm", "speed", "throttle", "pedal", "map", "boost", "gaugeKpa"))
        assertEquals("5000", c["rpm"])
        for (k in listOf("maf_gs", "load_grev", "timing_deg", "afr", "fbkc_deg", "knock_deg", "inj_pw_ms", "inj_duty_pct", "ve_pct")) assertEquals(k, "", c[k])
    }

    @Test fun theLineGoesOnOverEmptyCells() {
        val t = DoubleArray(40) { it * 0.05 + if (it >= 30) 20.0 else 0.0 }
        val none = BitSet()
        fun col(f: (Int) -> Boolean) = FloatArray(40) { if (f(it)) 1f else Float.NaN }
        assertNull("no empty cells", emptyCells(col { true }, t, none))
        assertNull("empty before the first reading and after the last", emptyCells(col { it in 5..20 }, t, none))
        assertEquals("a silence of twenty seconds of its own is a break", setOf(35), emptyCells(col { it % 5 == 0 && it != 30 }, t, none)!!.let { b -> (0 until 40).filter(b::get).toSet() })
        assertTrue("the log's own breaks stay as they are", none.isEmpty)
    }

    // ---- the warnings

    private class Said { val all = ArrayList<Pair<String, Alerts.Level>>(); val a = Analyzer(MemoryRuleStore(), { id, _, level, _ -> all += id to level }); var ms = 1_000_000L }

    /** Seven minutes of a warm cruise, then [seconds] of a pull in fast frames only. */
    private fun pull(seconds: Double, lambda: Float, fbkc: Float = 0f, fresh: Set<String> = setOf("rpm", "gaugeKpa", "afr", "load", "fbkc", "knock")): Said {
        val r = Said()
        val cruise = full.copy(rpm = 2500, throttlePct = 20f, pedalPct = 20f, mapKpa = 60f, mafGs = 15f, coolantC = 90)
        repeat(7 * 60 * 2) { r.ms += 500; r.a.process(RuleInput(cruise.copy(timeMs = r.ms), turbo = true, fbkc = 0f)) }
        r.all.clear()
        repeat((seconds / 0.05).toInt()) { i ->
            r.ms += 50
            r.a.pullFrame(RuleInput(cruise.copy(timeMs = r.ms, rpm = 2500 + i * 20, throttlePct = 100f, pedalPct = 100f, mapKpa = 200f, mafGs = 150f, injPwMs = 12f, lambda = lambda, knockDeg = fbkc),
                turbo = true, fbkc = fbkc), fresh)
        }
        return r
    }

    @Test fun leanUnderBoostIsToldOfWithinThePull() {
        assertEquals(listOf(Alerts.Level.DANGER), pull(4.0, 1.0f).all.filter { it.first == "leanBoost" }.map { it.second }.distinct())
        assertTrue("the sensor's lag at the start is not it", pull(1.5, 1.0f).all.isEmpty())
        assertTrue("rich", pull(6.0, 0.78f).all.isEmpty())
        assertTrue("λ 0.90 may be what the map asks for: the full read has the target", pull(6.0, 0.90f).all.isEmpty())
        assertTrue("a mixture of the last full read says nothing", pull(6.0, 1.0f, fresh = setOf("rpm", "gaugeKpa")).all.isEmpty())
    }

    @Test fun knockUnderBoostIsToldOfWithinThePull() {
        assertTrue(pull(3.0, 0.78f, fbkc = -6f).all.any { it == "fbkc" to Alerts.Level.DANGER })
        assertTrue(pull(3.0, 0.78f, fbkc = -2.8f).all.any { it.first == "fbkcPull" })
        assertTrue("the foot has just gone down", pull(1.2, 0.78f, fbkc = -6f).all.isEmpty())
        assertTrue("an old FBKC", pull(3.0, 0.78f, fbkc = -6f, fresh = setOf("rpm", "gaugeKpa", "afr")).all.isEmpty())
    }

    /** The turbo JECS units count the airflow as 1904400505 does, the twin turbo's by 247 g/s; others by the protocol's hundredth. */
    @Test fun theTurboJecsUnitsCountTheAirflowTheirWay() {
        val at = intArrayOf(EcuParams.MAF_H, EcuParams.MAF_L)
        fun full(rom: String): Float {
            EcuParams.mafCounts = RomFacts.mafCounts(rom)
            try { return EcuParams.decode(at, byteArrayOf(-1, -1), 0L).mafGs!! } finally { EcuParams.mafCounts = RomFacts.MAF_COUNTS }
        }
        for (rom in listOf("1604400405", "1604690505", "1644500505", "1904400505", "1944500405", "1944540405", "1944540505", "1944580505", "2304490005"))
            assertEquals(rom, 250f, full(rom), 1e-2f)
        for (rom in listOf("1A04440105", "1a04440205")) assertEquals(rom, 247f, full(rom), 1e-2f)
        // JECS too, an EJ201 and an EJ251 among them: nobody has told their scale
        for (rom in listOf("1842100605", "2344100705", "2A12007105", "4B04785207")) assertEquals(rom, 655.35f, full(rom), 1e-2f)
    }
}
