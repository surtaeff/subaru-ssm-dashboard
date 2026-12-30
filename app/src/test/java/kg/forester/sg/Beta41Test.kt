package kg.forester.sg

import kg.forester.sg.service.GuardState
import kg.forester.sg.data.HomeLayout
import kg.forester.sg.data.Repo
import kg.forester.sg.data.RevLights
import kg.forester.sg.data.ShiftNow
import kg.forester.sg.data.ShiftStyle
import kg.forester.sg.data.TripState
import kg.forester.sg.service.IdleRef
import kg.forester.sg.ssm.EngineId
import kg.forester.sg.ssm.EngineProfiles
import kg.forester.sg.ssm.SsmP1Defs
import kg.forester.sg.ui.MetricCtx
import kg.forester.sg.ui.Metrics
import kg.forester.sg.ui.carHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta41Test {
    /** A phone that froze the process in the background (a log of 2026-12-30): the log said the main thread was blocked for 49 s. */
    @Test fun aFrozenProcessIsNoStall() {
        val c = StallClock()
        assertNull(c.check(1000, 990, 1000))
        assertEquals(Stall.Frozen(49_100), c.check(50_100, 990, 49_100))
        assertNull("its tick is still in the queue", c.check(51_100, 990, 1000))
        assertNull("and then it runs", c.check(52_100, 51_200, 1000))
        assertEquals("process frozen by Android for 49.1 s", MainWatch.stallText(Stall.Frozen(49_100), emptyArray()))
    }

    /** One that is really stuck after the thaw is told as before, counted from the thaw. */
    @Test fun aStallAfterTheThawIsStillTold() {
        val c = StallClock()
        c.check(1000, 990, 1000)
        c.check(50_100, 990, 49_100)
        assertNull(c.check(53_100, 990, 1000))
        assertEquals(Stall.Blocked(4000, true), c.check(54_100, 990, 1000))
        assertEquals(Stall.Blocked(10_000, false), c.check(60_100, 990, 1000))
        assertEquals(Stall.Over(11_000), c.check(62_100, 61_100, 1000))
    }

    /** A pause a little long on a busy unit is no freeze, and the watch measures its own. */
    @Test fun aSlowTickIsNoFreeze() {
        val c = StallClock()
        assertNull(c.check(3500, 990, 2500))
        assertEquals(Stall.Blocked(4010, true), c.check(5000, 990, 1500))
        val s = File("src/main/java/kg/forester/sg/RunTrail.kt").readText()
        assertTrue("clock.check(now, ackMs, now - before)" in s)
        assertFalse("a freeze is no cause of an end", "Frozen" in File("src/main/java/kg/forester/sg/Crashes.kt").readText())
    }

    /** Set to 3200 the lights begin at 2080 and not 2000 below: the hint under them says the real revs. */
    @Test fun theHintSaysWhereTheLightsBegin() {
        assertEquals(2080, RevLights.from(3200))
        assertEquals(4300, RevLights.from(6300))
        for (at in listOf(2000, 3200, 6300, 9000)) {
            assertEquals(0, RevLights.next(ShiftNow(), true, ShiftStyle.LIGHTS, RevLights.from(at) - 1, at).lit)
            assertEquals(1, RevLights.next(ShiftNow(), true, ShiftStyle.LIGHTS, RevLights.from(at), at).lit)
        }
        val ui = File("src/main/java/kg/forester/sg/ui/LogSettingsScreens.kt").readText()
        assertFalse("за 2000 оборотов до порога" in ui)
        assertTrue("RevLights.from(at)} об/мин" in ui)
    }

    private val old = SsmP1Defs.Base(File("src/main/assets/ssm1_engine.json").readText())

    /** An A30113 (an EJ20G, 2026-12-30) sends 0 for its knock correction almost always: 0, not −32°. */
    @Test fun anOldUnitsQuietKnockByteIsZero() {
        val blocks = old.blocks(old.find("A30113")!!.rom)
        val (mb, addr) = blocks.single { it.first.key.startsWith("MB_RTRD") }
        assertEquals(0x15, addr)
        assertEquals(listOf(0.0, 1.0, 2.0), listOf(0, 1, 2).map { mb.value(it) })
        assertEquals("", mb.unit)
        assertTrue("не градусы" in SsmP1Defs.param(mb, addr).name)
        // the units FreeSSM describes itself keep its scaling
        assertTrue(old.roms.filter { it.source == "FreeSSM" }.any { "MB_RTRD" in it.mbs })
        assertTrue(old.roms.filter { it.source != "FreeSSM" }.none { "MB_RTRD" in it.mbs })
    }

    /** Up to beta40 the header asked to connect the ECU while a pre-1999 one was answering. */
    @Test fun theHeaderNamesAnOldUnitThatAnswers() {
        val e = EngineId.fromSsm1(old.find("A30113")!!, boostSeen = false)
        assertEquals("GF8" to "старый ЭБУ A30113", carHeader(e, "GF8", "", true))
        assertEquals("SUBARU" to "старый ЭБУ A30113", carHeader(e, "", "", false))
        assertTrue("it drives a wastegate", e.turbo)
        assertFalse(EngineId.fromSsm1(old.find("A30117")!!, boostSeen = false).turbo)
        assertTrue(EngineId.fromSsm1(old.find("A30117")!!, boostSeen = true).turbo)
        // no numbers of the later engines are held against it
        assertEquals(EngineProfiles.GENERIC, EngineProfiles.of(e))
        assertNull(IdleRef.forEngine(e))
        for (f in listOf("CarHeader", "CarSetup", "HealthScreen", "Engine3D"))
            assertTrue(f, "remember(init, old, " in File("src/main/java/kg/forester/sg/ui/$f.kt").readText())
    }

    /** One byte of 25 rpm: a lamp set above it would never come on. */
    @Test fun theLampOfAnOldUnitStaysWithinItsRevs() {
        val mb = old.blocks(old.find("A30113")!!.rom).single { it.first.key == "MB_EREV" }.first
        assertEquals(SsmP1Defs.MAX_RPM.toDouble(), mb.value(255)!!, 0.0)
        assertTrue("minOf(s.shiftRpm, kg.forester.sg.ssm.SsmP1Defs.MAX_RPM)" in File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText())
    }

    /** The EJ20G of 2026-12-30: half of the factory home screen was dashes, the log beside it had the throttle and the airflow in volts. */
    @Test fun theHomeOfAnOldUnitShowsWhatItSends() {
        val rom = old.find("A30113")!!.rom
        val avail = old.blocks(rom).map { (mb, addr) -> SsmP1Defs.param(mb, addr) }
        val cards = SsmP1Defs.homeCards(rom.mbs.keys)
        assertEquals(listOf("boost", "coolant", "battery", "throttle", "maf", "afr", "afcorr", "timing", "knock", "inj", "injDuty", "wgdc", "fuel", "rpm", "speed", "gps"), cards)
        // a reading of every block: each card but the GPS and the fuel, which come from elsewhere, has a number
        val values = old.blocks(rom).associate { (mb, _) -> mb.key to mb.value(60)!! }
        val now = MetricCtx(SsmP1Defs.snapshot(values, 1L), null, TripState(), null, GuardState(), values.mapKeys { SsmP1Defs.PREFIX + it.key })
        for (id in cards - "gps" - "fuel") assertTrue(id, Metrics.of(id, avail)!!.read(now) != null)
        val throttle = Metrics.of("throttle", avail)!!
        assertEquals("1.20 В", "%s %s".format(throttle.text(throttle.read(now)).replace(',', '.'), throttle.unit))
        assertEquals(0f to 5f, throttle.min to throttle.max)
        assertEquals("Дроссель", throttle.title)
        // the probe itself, not its minimum; read whether ticked or not
        assertEquals("SSM1_MB_O2_R_JECS", SsmP1Defs.standIn("afr", avail)!!.id)
        assertTrue(SsmP1Defs.standsIn("MB_O2_R") && SsmP1Defs.standsIn("MB_QA_Lseries") && !SsmP1Defs.standsIn("MB_O2_Rmax"))
        // what it hasn't got stays without a stand-in, and a newer unit's cards are their own
        assertNull(SsmP1Defs.standIn("boost", avail))
        assertEquals("%", Metrics.of("throttle", emptyList())!!.unit)
    }

    @Test fun theOldUnitsHomeGivesWayToTheDriversOwn() {
        val on = { s: String -> HomeLayout.parse(s).filter { it.on }.map { it.id } }
        try {
            assertEquals("", HomeLayout.effective("", small = false))
            Repo.oldUnitCards.value = SsmP1Defs.homeCards(old.find("A30113")!!.rom.mbs.keys)
            // three rows of five: with the boost there is one card too many, and the last, the GPS, waits in the editor
            val fits = Repo.oldUnitCards.value - "gps"
            assertEquals(15, fits.size)
            assertEquals(fits, on(HomeLayout.effective("", small = false)))
            assertEquals(fits, on(HomeLayout.effective(HomeLayout.atmoDefault(), small = false)))
            val small = on(HomeLayout.effective("", small = true))
            assertEquals(8, small.size)
            assertTrue(small.toString(), "boost" in small && "intake" !in small && small.containsAll(listOf("coolant", "battery", "timing")))
            val own = HomeLayout.board.format(HomeLayout.board.defaults.map { it.copy(on = it.id == "boost" || it.id == "coolant") })
            assertEquals(own, HomeLayout.effective(own, small = false))
        } finally { Repo.oldUnitCards.value = emptyList() }
        // an SSM2 ECU on the cable forgets it, a pre-1999 one says it on connecting
        val service = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue("Repo.settings.oldUnitCards = emptyList()" in service && "Repo.settings.oldUnitCards = kg.forester.sg.ssm.SsmP1Defs.homeCards(" in service)
    }
}
