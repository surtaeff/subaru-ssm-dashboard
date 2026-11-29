package kg.forester.sg

import kg.forester.sg.data.CarMods
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.service.WarmLatch
import kg.forester.sg.service.Warmup
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cold engine warning by the thermostat, warm once per drive, the oil (group «Идеи», 2026-11-28/29). */
class WarmupTest {
    @Test fun thresholdsFollowTheThermostat() {
        // stock: where every EJ ends its warm-up enrichment, as before
        assertEquals(80, Warmup.warmC(null))
        assertEquals(74, Warmup.warmC(78))
        assertEquals(72, Warmup.warmC(76))
        assertEquals(67, Warmup.warmC(71))
        assertEquals(64, Warmup.warmC(68))
        // a hotter one than stock never raises the line over 80
        assertEquals(80, Warmup.warmC(88))
        // the rules' warm engine: 75 as before on the stock one, never over the warm line
        assertEquals(75, Warmup.rulesWarmC(null))
        assertEquals(64, Warmup.rulesWarmC(68))
        // thermostat stuck open: 72 as before on the stock one, 58 on a TAMA 68
        assertEquals(72, Warmup.stuckOpenC(null))
        assertEquals(58, Warmup.stuckOpenC(68))
        assertEquals(68, Warmup.stuckOpenC(78))
    }

    @Test fun oilWarmNeedsASensorOrTheCoolantNearTheLine() {
        assertTrue(Warmup.oilWarm(75f, estimated = false, coolant = 50, warmC = 80))
        assertFalse(Warmup.oilWarm(74f, estimated = false, coolant = 79, warmC = 80))
        // the estimate runs ahead of the coolant: alone it says nothing on a cold engine
        assertFalse(Warmup.oilWarm(85f, estimated = true, coolant = 60, warmC = 80))
        assertTrue(Warmup.oilWarm(90f, estimated = true, coolant = 77, warmC = 80))
        assertFalse(Warmup.oilWarm(79f, estimated = true, coolant = 79, warmC = 80))
        assertFalse(Warmup.oilWarm(null, estimated = true, coolant = 79, warmC = 80))
        assertFalse(Warmup.oilWarm(Float.NaN, estimated = false, coolant = 79, warmC = 80))
    }

    @Test fun coldStartIsColdUntilTheWarmLine() {
        val l = WarmLatch()
        assertTrue(l.cold(true, 20, 15f, true, 80, engineStart = true))
        for (c in 21..79) assertTrue("$c", l.cold(true, c, c - 5f, true, 80, engineStart = false))
        assertFalse(l.cold(true, 80, 75f, true, 80, engineStart = false))
    }

    /** Evgeniy: winter highway, the radiator takes the coolant to 79 with the oil at 90. */
    @Test fun aWinterHighwayDipAfterWarmingIsNotCold() {
        val l = WarmLatch()
        l.cold(true, 30, 25f, true, 80, engineStart = true)
        assertFalse(l.cold(true, 82, 85f, true, 80, engineStart = false))
        for (c in listOf(79, 78, 77, 74, 70)) assertFalse("$c", l.cold(true, c, 90f, true, 80, engineStart = false))
        // even with the oil estimate gone (a link loss), still the same warm engine
        assertFalse(l.cold(true, 76, null, true, 80, engineStart = false))
    }

    /** Daniel: the coolant never got to 80 this drive (77 on the highway), the oil estimate is at 100. */
    @Test fun warmOilAloneIsWarmWithTheCoolantNearTheLine() {
        val l = WarmLatch()
        assertTrue(l.cold(true, 60, 70f, true, 80, engineStart = true))
        assertFalse(l.cold(true, 77, 100f, true, 80, engineStart = false))
        // and it stays warm when the estimate falls back for a moment
        assertFalse(l.cold(true, 76, 78f, true, 80, engineStart = false))
    }

    @Test fun aRealOilSensorAt75IsWarm() {
        val l = WarmLatch()
        assertTrue(l.cold(true, 60, 60f, false, 80, engineStart = true))
        assertFalse(l.cold(true, 70, 75f, false, 80, engineStart = false))
    }

    @Test fun aShortStopKeepsItWarmANightStartsOver() {
        val l = WarmLatch()
        l.cold(true, 85, 95f, true, 80, engineStart = true)
        // engine off at the shop
        assertFalse(l.cold(false, 84, null, true, 80, engineStart = false))
        // restart ten minutes later, the coolant down to 72 in the frost: the same warm engine
        assertFalse(l.cold(true, 72, 67f, true, 80, engineStart = true))
        // the next morning: 5° at the start, cold again
        assertTrue(l.cold(true, 5, 0f, true, 80, engineStart = true))
        assertTrue(l.cold(true, 70, 65f, true, 80, engineStart = false))
    }

    @Test fun noCoolantOrEngineOffIsNeverCold() {
        val l = WarmLatch()
        assertFalse(l.cold(true, null, null, true, 80, engineStart = true))
        assertFalse(l.cold(false, 10, null, true, 80, engineStart = false))
    }

    /** gt86: a TAMA 68 on an EJ255, the coolant at 66–70 on the move in winter. */
    @Test fun aColdThermostatMovesTheLine() {
        val l = WarmLatch()
        val w = Warmup.warmC(68)
        assertTrue(l.cold(true, 40, 35f, true, w, engineStart = true))
        assertTrue(l.cold(true, 63, 60f, true, w, engineStart = false))
        assertFalse(l.cold(true, 64, 62f, true, w, engineStart = false))
        assertFalse(l.cold(true, 60, 75f, true, w, engineStart = false))
    }

    // ---- the rules

    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
        fun texts(id: String) = said.filter { it.first == id }.map { it.third }
    }

    private fun cruise(t: Long, c: Int, rpm: Int = 2500, speed: Int = 90, intake: Int = 25) = EcuSnapshot(
        timeMs = t, coolantC = c, rpm = rpm, speedKmh = speed, timingDeg = 30f, intakeC = intake, mafGs = 30f, throttlePct = 25f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = 60f, afCorrPct = 0.8f, afLearnPct = 2f, lambda = 1f,
    )

    @Test fun theGuardsVerdictKeepsAPullOnAWarmEngineQuiet() {
        val r = Run()
        // 77° on the highway, revving to 4500 for an overtake: the guard says warm (warmed once / oil)
        r.feed(60) { RuleInput(cruise(it, 77, rpm = 4500), oilC = 98f, cold = false) }
        assertFalse(r.ids().contains("cold"))
        // the same with the guard saying cold: the warning as before
        val c = Run()
        c.feed(30) { RuleInput(cruise(it, 70, rpm = 4500), oilC = 65f, cold = true) }
        assertTrue(c.ids().contains("cold"))
    }

    @Test fun aColdThermostatSaysItsOwnLine() {
        val mods = CarMods(thermostat = 68)
        val warm = Run()
        warm.feed(30) { RuleInput(cruise(it, 66, rpm = 4500), mods = mods) }
        assertFalse(warm.ids().contains("cold"))
        val cold = Run()
        cold.feed(30) { RuleInput(cruise(it, 55, rpm = 4500), mods = mods) }
        assertTrue(cold.texts("cold").first(), cold.texts("cold").first().contains("прогрет он с 64"))
        // stock: the text keeps its 80
        val stock = Run()
        stock.feed(30) { RuleInput(cruise(it, 70, rpm = 4500)) }
        assertTrue(stock.texts("cold").first().contains("прогрет он с 80"))
    }

    /** The owner: a hot region, 40+ in summer. A cold thermostat must not loosen the overheating warnings. */
    @Test fun overheatingIsTheSameWithAColdThermostat() {
        for (mods in listOf(CarMods(), CarMods(thermostat = 68))) {
            val r = Run()
            r.feed(6 * 60) { RuleInput(cruise(it, 92, intake = 48), mods = mods) }
            assertFalse(r.ids().toString(), r.ids().any { it in setOf("hot", "warm102", "hotSpeed", "cold") })
            r.feed(60) { RuleInput(cruise(it, 103, intake = 52), mods = mods) }
            assertTrue("${mods.thermostat}: ${r.ids()}", r.ids().contains("warm102"))
            assertTrue(r.ids().contains("hotSpeed"))
            r.feed(10) { RuleInput(cruise(it, 106, intake = 52), mods = mods) }
            assertTrue(r.ids().contains("hot"))
        }
    }

    @Test fun hotAirAloneTripsNothing() {
        // 45° in the shade, the intake at 60 in traffic, the coolant at its fan point: no warning of any kind
        val r = Run()
        r.feed(10 * 60) { RuleInput(cruise(it, 96, rpm = 900, speed = 0, intake = 60).copy(throttlePct = 0f, mafGs = 4f), mods = CarMods(thermostat = 68)) }
        assertTrue(r.ids().toString(), r.ids().none { it in setOf("hot", "warm102", "hotSpeed", "cold", "coldBoost", "heatSoak", "thermostat") })
    }

    // ---- «Доработки машины»

    @Test fun thermostatIsKeptInTheModsAndChangesNoBoostNorm() {
        val m = CarMods(downpipe = true, thermostat = 68)
        assertEquals(m, CarMods.parse(m.encode()))
        assertEquals(CarMods(), CarMods.parse(CarMods().encode()))
        assertNull(CarMods.parse("thermo=abc").thermostat)
        assertNull(CarMods.parse("thermo=7").thermostat)
        assertEquals(76, CarMods.parse("tune=stock,thermo=76").thermostat)
        // a thermostat is no reason to learn the boost again, nor a series of its own on the dyno
        assertEquals(CarMods().boostKey, CarMods(thermostat = 68).boostKey)
        assertEquals("", CarMods(thermostat = 68).tag())
        // older settings without it read as stock
        assertNull(CarMods.parse("catFront,tune=stage1").thermostat)
        assertEquals(listOf(null, 78, 76, 71, 68), Warmup.CHOICES)
    }
}
