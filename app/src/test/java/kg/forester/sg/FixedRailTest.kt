package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.BoxInput
import kg.forester.sg.service.FuelRegulator
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The review's «FIXED is ambiguous»: a returnless rail, or a referenced regulator with its hose off, had no pressure
 * check at all. Now it is held against its own norm, the median of its first steady samples, ±0.5 bar (spec B-15).
 */
class FixedRailTest {
    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
        fun last(id: String) = said.last { it.first == id }
    }

    private fun cruise(t: Long, map: Float = 55f) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = map, afCorrPct = if ((t / 500) % 2 == 0L) 1.5f else -1.2f,
        afLearnPct = 2.3f, lambda = 1f,
    )

    private fun idle(t: Long) = cruise(t).copy(rpm = 750, speedKmh = 0, throttlePct = 0f, mafGs = 2.6f, mapKpa = 35f)

    /**
     * Six minutes warm, then three minutes of cruise and coasting with the rail fixed at 3.0 bar: a fixed regulator,
     * for good (60+ steady samples in each manifold bin; before that a later change of the rail could still turn it).
     */
    private fun fixedCar(): Run = Run().also { r ->
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        var k = 0
        r.feed(180) { t -> val map = if (k++ % 20 < 10) 85f else 30f; RuleInput(cruise(t, map), box = BoxInput(fuelBar = 3.0f)) }
    }

    @Test fun theNormIsTheMedianOfTheFirstSteadySamples() {
        val f = FuelRegulator()
        repeat(FuelRegulator.MIN_NORM - 1) { f.feed(-0.6f, 3.0f) }
        assertNull(f.railMedian)
        f.feed(-0.6f, 3.0f)
        assertEquals(3.0f, f.railMedian!!, 0.001f)
        // a few pulses either side don't move a median
        repeat(20) { f.feed(-0.6f, if (it % 2 == 0) 2.2f else 3.9f) }
        assertEquals(3.0f, f.railMedian!!, 0.001f)
        // and samples past the first 300 don't either: a slow change is told, not learnt
        repeat(FuelRegulator.NORM_SAMPLES) { f.feed(-0.6f, 3.0f) }
        repeat(1000) { f.feed(-0.6f, 2.0f) }
        assertEquals(3.0f, f.railMedian!!, 0.001f)
        f.reset()
        assertNull(f.railMedian)
    }

    @Test fun aFixedRailDroppingOffItsNormIsTold() {
        val r = fixedCar()
        r.feed(30) { RuleInput(idle(it), box = BoxInput(fuelBar = 2.3f)) }
        val (id, level, text) = r.last("fuelDp")
        assertEquals("fuelDp", id)
        assertEquals(Alerts.Level.WARN, level)
        assertTrue(text, text.contains("ниже обычного для этой машины (около 3"))
    }

    @Test fun withinHalfABarItIsQuietAndAboveItIsAnInfo() {
        val ok = fixedCar()
        ok.feed(60) { RuleInput(idle(it), box = BoxInput(fuelBar = 3.3f)) }
        assertFalse(ok.ids().contains("fuelDp"))
        val high = fixedCar()
        high.feed(30) { RuleInput(idle(it), box = BoxInput(fuelBar = 3.7f)) }
        assertEquals(Alerts.Level.INFO, high.last("fuelDp").second)
        assertTrue(high.last("fuelDp").third.contains("выше обычного"))
    }

    @Test fun aReferencedRegulatorKeepsTheOldRuleOnly() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        var k = 0
        r.feed(60) { t -> val map = if (k++ % 20 < 10) 85f else 30f; RuleInput(cruise(t, map), box = BoxInput(fuelBar = 3.0f + (map - 95f) / 100f)) }
        // 2.6 at idle (gauge −0.6): 3.2 over the manifold, normal; the own-norm check doesn't apply
        r.feed(60) { RuleInput(idle(it), box = BoxInput(fuelBar = 2.6f)) }
        assertFalse(r.ids().contains("fuelDp"))
    }
}
