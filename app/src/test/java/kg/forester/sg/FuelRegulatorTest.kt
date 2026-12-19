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
import org.junit.Assert.assertTrue
import org.junit.Test

/** The «fuel pressure over the manifold» norm is a referenced regulator's: a returnless rail must not read as stuck high. */
class FuelRegulatorTest {
    private class Run {
        val said = ArrayList<Pair<String, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, _: Alerts.Level, _ -> said += id to text }) { }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
        fun text(id: String) = said.last { it.first == id }.second
    }

    private fun cruise(t: Long, map: Float = 55f) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = map, afCorrPct = if ((t / 500) % 2 == 0L) 1.5f else -1.2f,
        afLearnPct = 2.3f, lambda = 1f,
    )

    private fun idle(t: Long) = cruise(t).copy(rpm = 750, speedKmh = 0, throttlePct = 0f, mafGs = 2.6f, mapKpa = 35f)

    /** Six minutes warm, then a minute of cruise and coasting (manifold −40 and −70 kPa) with [rail] by the manifold gauge. */
    private fun drive(r: Run, rail: (Float) -> Float) {
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        var k = 0
        r.feed(60) { t -> val map = if (k++ % 20 < 10) 85f else 30f; RuleInput(cruise(t, map), box = BoxInput(fuelBar = rail((map - 95f) / 100f))) }
    }

    @Test fun theSlopeTellsTheRegulator() {
        val ref = FuelRegulator()
        val fixed = FuelRegulator()
        repeat(60) { i -> val g = -0.7f + (i % 8) * 0.1f; ref.feed(g, 3.0f + g); fixed.feed(g, 3.0f) }
        assertEquals(FuelRegulator.Kind.REFERENCED, ref.kind)
        assertEquals(FuelRegulator.Kind.FIXED, fixed.kind)
        // a manifold that hasn't moved says nothing
        val still = FuelRegulator()
        repeat(200) { still.feed(-0.6f, 3.0f) }
        assertEquals(FuelRegulator.Kind.UNKNOWN, still.kind)
    }

    @Test fun aReturnlessRailIsNoStuckRegulator() {
        val r = Run()
        // the rail fixed at 3.0 bar over the atmosphere while the manifold swings: 3.6 «over the manifold» at idle
        drive(r) { 3.0f }
        r.feed(60) { RuleInput(idle(it), box = BoxInput(fuelBar = 3.0f)) }
        assertFalse(r.ids().contains("fuelDp"))
    }

    @Test fun aReferencedRegulatorStillWarnsBothWays() {
        val high = Run()
        drive(high) { g -> 3.9f + g }
        high.feed(40) { RuleInput(idle(it), box = BoxInput(fuelBar = 3.3f)) }
        assertTrue(high.text("fuelDp").contains("выше"))
        val low = Run()
        drive(low) { g -> 2.2f + g }
        low.feed(40) { RuleInput(idle(it), box = BoxInput(fuelBar = 1.6f)) }
        assertTrue(low.text("fuelDp").contains("ниже"))
    }

    @Test fun lowPressureIsToldBeforeTheRegulatorIsKnown() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        r.feed(40) { RuleInput(idle(it), box = BoxInput(fuelBar = 1.6f)) }
        assertTrue(r.text("fuelDp").contains("ниже"))
    }
}
