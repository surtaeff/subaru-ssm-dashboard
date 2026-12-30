package kg.forester.sg

import kg.forester.sg.data.AlertKinds
import kg.forester.sg.service.DynoCalc
import kg.forester.sg.service.DynoPoint
import kg.forester.sg.service.DynoRun
import kg.forester.sg.service.GuardState
import kg.forester.sg.service.LockWatch
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.LogRow
import kg.forester.sg.service.Ssm1Plan
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.LockState
import kg.forester.sg.ssm.Ssm1Map
import kg.forester.sg.ssm.SsmP1Defs
import kg.forester.sg.ssm.TcuSnapshot
import kg.forester.sg.ui.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta46Test {
    /** A phone unplugged from the car is not a head unit left on: «Связи с ЭБУ нет, а магнитола работает» has nothing to say there. */
    @Test
    fun aPhoneIsNoHeadUnitLeftOn() {
        assertFalse(AlertKinds.fits("headUnitOn", phone = true))
        assertTrue(AlertKinds.fits("headUnitOn", phone = false))
        // the battery's own warnings are the car's, whatever shows them
        assertTrue(AlertKinds.fits("battLow", phone = true))
    }

    @Test
    fun theListOfWarningsLeavesItOutOnAPhoneOnly() {
        fun keys(phone: Boolean) = AlertKinds.groupsFor(phone).flatMap { it.second }.map { it.key }
        assertEquals(AlertKinds.ALL.map { it.key }.toSet(), keys(false).toSet())
        assertEquals(setOf("headUnitOn"), keys(false).toSet() - keys(true).toSet())
        assertTrue(AlertKinds.groupsFor(true).all { it.second.isNotEmpty() })
    }

    /** The figures of a real pull (a variator, lock-up 99 %): the revs read 250 ms before the turbine, on the way up and down. */
    @Test
    fun aLockedConverterDoesNotSlipOnAPull() {
        // going up: 4443 before, 4762 after, the turbine at 4576 in between
        val up = LockWatch.rpmAt(4443, 9210L, 4762, 9661L, 9440L)!!
        assertTrue("$up", up in 4600..4612)
        val t = TcuSnapshot(turbineRpm = 4576, lockUpPct = 99f)
        assertEquals(-3f, LockWatch.slip(4443, 4576)!!, 0.1f)
        assertTrue(LockWatch.settled(t, up).slipPct!! in 0f..1.5f)
        // coming down: 5356 before, 4997 after, the turbine at 5120; by the old revs it read as «блокируется»
        val stale = LockWatch.slip(5356, 5120)!!
        assertEquals(LockState.ENGAGING, LockState.of(99f, stale, 0L))
        val down = LockWatch.rpmAt(5356, 22_393L, 4997, 22_805L, 22_600L)!!
        assertEquals(LockState.LOCKED, LockWatch.settled(TcuSnapshot(turbineRpm = 5120, lockUpPct = 99f), down).lock)
    }

    @Test
    fun theRevsAreTakenOnlyBetweenTwoCloseSamples() {
        assertEquals(null, LockWatch.rpmAt(3000, 1000L, 3100, 4000L, 2000L)) // three seconds apart: a shift may lie between
        assertEquals(null, LockWatch.rpmAt(3000, 1000L, 3100, 1500L, 1600L)) // the read came after both
        assertEquals(null, LockWatch.rpmAt(3000, 1500L, 3100, 1500L, 1500L))
        assertEquals(null, LockWatch.rpmAt(null, 1000L, 3100, 1500L, 1200L))
    }

    @Test
    fun aWornClutchIsNotForgivenByTheNextSample() {
        val t = TcuSnapshot(turbineRpm = 2200, lockUpPct = 95f, slipPct = 12f, lock = LockState.SLIPPING)
        val s = LockWatch.settled(t, 2500)
        assertEquals(LockState.SLIPPING, s.lock)
        assertEquals(12f, s.slipPct!!, 0.01f)
        // no turbine speed in the read (the ATF alone): nothing to work out
        val atf = TcuSnapshot(atfC = 80)
        assertEquals(atf, LockWatch.settled(atf, 2500))
    }

    /** A pull at −16 °C and 99.4 kPa: 260 hp at the wheels are 237 on a dyno's sheet; +25 °C at the coast says nothing. */
    @Test
    fun theDynoSaysWhatAStandWould() {
        assertEquals(237f, 260f * DynoCalc.weatherFactor(-16, 99.4f)!!, 0.5f)
        assertTrue(DynoCalc.weatherFactor(40, 92f)!! > 1.05f) // a hot day in the hills: more than was measured
        assertNull(DynoCalc.weatherFactor(25, 99.5f))
        assertNull(DynoCalc.weatherFactor(null, 99f)); assertNull(DynoCalc.weatherFactor(-16, null))
        assertNull(DynoCalc.weatherFactor(-45, 99f)); assertNull(DynoCalc.weatherFactor(20, 40f))
    }

    /** A 6MT's gears learned right at last: the pulls saved as «4-я» before that were in 3rd. */
    @Test
    fun anOldPullIsCalledByTheGearsKnownNow() {
        fun run(ratio: Float, gear: Int?, k: Float = 1f) = DynoRun(1L, 1620f, k, gear, ratio, null, -16, 99.4f, 85, 1f, DynoCalc.ALGO)
        val learned = listOf(119f, 73.4f, 50f, 36.8f, 31.6f)
        assertEquals(3, DynoCalc.gearOf(run(50.1f, 4), learned, automatic = false))
        assertEquals(4, DynoCalc.gearOf(run(36.7f, 5), learned, automatic = false))
        // the pull keeps true km/h, the gears the ECU's own
        assertEquals(3, DynoCalc.gearOf(run(50f / 0.95f, 4, 0.95f), learned, automatic = false))
        assertEquals(4, DynoCalc.gearOf(run(50.1f, 4), emptyList(), automatic = false))
        assertEquals(2, DynoCalc.gearOf(run(50.1f, 2), learned, automatic = true))
        assertNull(DynoCalc.gearOf(run(60f, null), emptyList(), automatic = false))
    }

    /** An A30113's ride: the airflow byte was called volts (0.16 at idle, 5.10 from 4700 rpm), the probe gave 1.62 V. */
    @Test
    fun anA301sAirflowIsNoVoltageAndItsProbeStaysUnderAVolt() {
        val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
        val mb = base.blocks(base.find("A30113")!!.rom).associate { (b, addr) -> b.key to (b to addr) }
        assertFalse("MB_QA" in mb || "MB_O2_R" in mb)
        val air = mb.getValue("MB_QARAW")
        assertEquals(0x0C, air.second); assertEquals("", air.first.unit)
        assertEquals(255.0, SsmP1Defs.scale(255.0, air.first.formula)!!, 0.0)
        val probe = mb.getValue("MB_O2_R_JECS").first
        assertEquals(0.79, SsmP1Defs.scale(81.0, probe.formula)!!, 0.005) // the ride's highest, at full throttle
        assertEquals("Лямбда-зонд (напряжение)", probe.ru)
        // the home card says it is a bare number, the unit's cards are the same as before
        val avail = base.blocks(base.find("A30113")!!.rom).map { (b, addr) -> SsmP1Defs.param(b, addr) }
        assertEquals("MAF (код)", Metrics.of("maf", avail)!!.title)
        assertTrue(SsmP1Defs.homeCards(mb.keys).containsAll(listOf("maf", "afr", "throttle")))
        assertEquals(3, Ssm1Plan.every("MB_QARAW")); assertEquals(3, Ssm1Plan.every("MB_O2_R_JECS"))
        // the units before them keep the sensor's volts
        val old = base.blocks(base.find("744014")!!.rom).map { it.first.key }
        assertTrue("MB_QA" in old && "MB_QARAW" !in old)
    }

    /** The same car's ride with the pressures ticked: 128 with the engine off, 74 at idle, 176 at the 0.5 bar of its own gauge, on a day of 754 mmHg. */
    @Test
    fun anA301sPressuresAreABoost() {
        val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
        val rom = base.find("A30113")!!.rom
        val blocks = base.blocks(rom)
        assertEquals(0x20, blocks.single { it.first.key == "MB_MAPREL" }.second)
        assertEquals(0x1F, blocks.single { it.first.key == "MB_BAROKPA" }.second)
        fun at(map: Int, atm: Int? = 94, rpm: Double = 800.0): EcuSnapshot {
            val read = listOfNotNull("MB_MAPREL" to map, atm?.let { "MB_BAROKPA" to it }).associate { (k, raw) -> k to blocks.single { it.first.key == k }.first.value(raw)!! }
            return SsmP1Defs.snapshot(read + ("MB_EREV" to rpm), 0L)
        }
        at(128).let { assertEquals(0f, it.gaugeKpa!!, 0f); assertEquals(752f, it.atmKpa!! * 7.50062f, 0.5f); assertEquals(it.atmKpa!!, it.mapKpa!!, 0f) }
        assertEquals(42.7f, at(74).mapKpa!!, 0.1f)
        assertEquals(0.51f, at(176, rpm = 4200.0).boostBar!!, 0.005f)
        // the atmosphere is read once in twelve rounds: the boost does not wait for it, nor for one that is nonsense
        at(176, atm = null).let { assertNull(it.mapKpa); assertEquals(0.51f, it.boostBar!!, 0.005f) }
        assertEquals(0.51f, at(176, atm = 0).copy(atmKpa = 100.3f).boostBar!!, 0.005f)
        // an engine with no sensor there answers one end of the byte
        for (junk in listOf(0, 255)) at(junk).let { assertNull(it.gaugeKpa); assertNull(it.mapKpa) }

        // on the home screen, in the log's own columns, and read as often as the revs
        assertEquals("boost", SsmP1Defs.homeCards(rom.mbs.keys).first())
        // the map without a wastegate: no boost's card until this ROM has shown one; the rest of the cards stay the same
        val noGate = base.find("A30117")!!.rom.mbs.keys
        assertFalse("boost" in SsmP1Defs.homeCards(noGate))
        assertEquals(listOf("boost") + SsmP1Defs.homeCards(noGate), SsmP1Defs.homeCards(noGate, boostSeen = true))
        assertEquals("boost_kpa", SsmP1Defs.column("SSM1_MB_MAPREL")); assertEquals("atm_kpa", SsmP1Defs.column("SSM1_MB_BAROKPA"))
        val asked = listOf("MB_VB", "MB_TW", "MB_ADVS", "MB_QARAW", "MB_TIM", "MB_O2_R_JECS", "MB_RTRDRAW", "MB_ALPHA_R", "MB_WGC", "MB_MAPREL", "MB_BAROKPA")
        val plan = Ssm1Plan()
        val rounds = List(300) { plan.next(asked, Ssm1Plan.SLOTS_QUICK) }.drop(4)
        assertTrue(rounds.all { it.size == 4 } && rounds.count { "MB_MAPREL" in it } > 280)
        assertTrue(rounds.count { "MB_ADVS" in it } >= 95 && rounds.count { "MB_BAROKPA" in it } >= 20)
        assertTrue(base.blocks(base.find("744014")!!.rom).none { "MAP" in it.first.key })
    }

    /** A friend's ride of an A30113 had 20 empty columns of 35, and the chooser offered them all, ticked. */
    @Test
    fun anOldUnitsLogHasOnlyWhatItGives() {
        val base = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())
        val gc8 = base.find("A30113")!!
        val given = LogColumns.ofOldUnit(gc8.rom.mbs.keys)
        assertEquals(setOf("rpm", "speed_kmh", "coolant_c", "battery_v", "timing_deg", "inj_pw_ms", "inj_duty_pct", "fuel_lh", "af_corr_pct",
            "wgdc_pct", "boost_kpa", "boost_bar", "atm_kpa", "map_kpa", "oil_c", "oil_estimated"), given)
        assertTrue(LogColumns.all.map { it.key }.containsAll(given))
        // an own wideband fills the mixture's column of any car
        assertEquals(setOf("afr", "lambda"), LogColumns.ofOldUnit(gc8.rom.mbs.keys, ownAfr = true) - given)
        // a unit with no pressure: no boost
        assertTrue(LogColumns.ofOldUnit(base.find("744014")!!.rom.mbs.keys).none { "boost" in it || it == "map_kpa" })

        // the chooser: by that list on an old unit, by the values of the moment on another car; the phone's own columns always
        val row = LogRow(EcuSnapshot(timeMs = 5, rpm = 800, coolantC = 80), null, null, null, GuardState(), elapsedMs = 0L)
        fun gives(key: String, old: Set<String>?, mt: Boolean = false) = LogColumns.gives(LogColumns.all.single { it.key == key }, row, old, mt)
        assertTrue(gives("boost_kpa", given) && gives("gps_lat", given) && !gives("iam", given) && !gives("gear", given))
        assertTrue(gives("coolant_c", null) && gives("gear", null) && !gives("gear", null, mt = true) && !gives("avcs_deg", null))
    }

    /** A sensor unplugged between two maps shows as its bit; the live values that move by themselves do not. */
    @Test
    fun aMapOfAnOldUnitsMemoryShowsTheBitOfASensor() = kotlinx.coroutines.runBlocking {
        val memory = IntArray(0x100) { it xor 0x5A }
        val asked = ArrayList<Int>(); val told = ArrayList<Int>()
        suspend fun take() = Ssm1Map.take(0..0xFF, { told += it }) { a -> asked += a; a.map { if (it == 0x30) null else memory[it] } }
        val one = take()!!
        assertEquals((0..0xFF).toList(), asked)
        assertEquals(100, told.last()); assertEquals(told.sorted(), told)
        assertEquals(16, Ssm1Map.lines(one).size)
        assertEquals("0030: -- 6B 68 69 6E 6F 6C 6D 62 63 60 61 66 67 64 65", Ssm1Map.lines(one)[3])
        assertNull(Ssm1Map.compare("A30113", one, setOf(0x07)))
        memory[0x07] = 1; memory[0x45] = memory[0x45] xor 0x08
        val two = Ssm1Map.compare("A30113", take()!!, setOf(0x07))!!
        assertEquals(listOf("0045 1F→17 (bit 4)"), two.map { it.text() })
        assertEquals(emptyList<Ssm1Map.Change>(), Ssm1Map.compare("A30113", take()!!, setOf(0x07)))
        // another unit's map is no "before" of this one
        assertNull(Ssm1Map.compare("744014", take()!!, emptySet()))
        // the unit gone half way: no map, and no waiting for the rest
        var n = 0
        assertNull(Ssm1Map.take(0..0xFF, {}) { a -> n += a.size; a.map { if (it < 0x20) 1 else null } })
        assertEquals(0x30, n)
        assertNull(Ssm1Map.take(0..0xFF, {}) { null })
    }

    /** The run before ended at 6250 with the throttle closed: «падает после 7150, было 6250 (+900)» compared a fall with a lift. */
    @Test
    fun aPullThatEndedIsNoEarlierFallOfPower() {
        fun c(vararg hp: Pair<Int, Float>) = hp.map { (r, p) -> DynoPoint(r, p, 300f) }
        val long = c(5750 to 250f, 6250 to 260f, 6750 to 255f, 7150 to 250f, 7250 to 247f)
        val short = c(5250 to 255f, 5750 to 272f, 6250 to 262f)
        assertEquals("Мощность падает после 7150, прошлый заезд закончился на 6250", DynoCalc.compareLines(long, short)[1])
        assertEquals("Мощность не упала до конца заезда, прошлый закончился на 6250", DynoCalc.compareLines(long.take(3), short)[1])
        // a fall it did see to the end is compared as before, and so is one that comes earlier than that end
        val seen = short + c(6500 to 250f)
        assertEquals("Мощность падает после 7150, было 6250 (+900)", DynoCalc.compareLines(long, seen)[1])
        assertEquals("Мощность падает после 6000, было 6250 (-250)", DynoCalc.compareLines(c(5500 to 260f, 6000 to 240f, 6100 to 230f), short)[1])
    }
}
