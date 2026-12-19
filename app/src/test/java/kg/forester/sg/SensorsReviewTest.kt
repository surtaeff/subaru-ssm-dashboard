package kg.forester.sg

import kg.forester.sg.data.SensorBox
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.BoxInput
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cases found in the review of wip/sensors (docs/handoff/sensors-review-state.md): each failed before its fix. */
class SensorsReviewTest {
    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
        fun text(id: String) = said.last { it.first == id }.third
    }

    private fun cruise(t: Long, map: Float = 55f) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = map, afCorrPct = if ((t / 500) % 2 == 0L) 1.5f else -1.2f,
        afLearnPct = 2.3f, lambda = 1f,
    )

    private fun idle(t: Long, map: Float = 35f) = cruise(t).copy(rpm = 700, speedKmh = 0, throttlePct = 0f, mafGs = 2.8f, mapKpa = map)

    @After fun clean() { SensorBox.slots.value = emptyList(); SensorBox.readings.value = emptyMap(); SensorBox.enabled.value = false }

    // ---- the idle rules' P/N gate with the TCU read every ~3.3 s (fast poll: EcuService.fastTcuGapMs ≥ 3000 ms,
    // the guard hands it on only while ≤ 2.5 s old, EngineGuard tFresh): one sample in seven has no transmission

    /** [range] read at every 7th sample (3.5 s apart), handed on while ≤ 2.5 s old, as the guard does. */
    private fun everyThreeSeconds(range: String): (Long) -> TcuSnapshot? {
        var k = 0
        var at = 0L
        return { now -> if (k++ % 7 == 0) at = now; if (now - at <= 2500L) TcuSnapshot(timeMs = at, range = range, gear = 1) else null }
    }

    @Test fun aParkedAutomaticWithItsGearboxReadEveryThreeSecondsStillSpeaks() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it), automatic = true, displacementL = 2.0f) }
        val t = everyThreeSeconds("P/N")
        // 46 kPa in P/N on a warm engine: the 43 kPa limit, as with the gearbox read every sample (IdleGateTest)
        r.feed(90) { RuleInput(idle(it, map = 46f), t = t(it), automatic = true, displacementL = 2.0f) }
        assertTrue(r.ids().contains("idleMap"))
    }

    @Test fun inDWithTheGearboxReadEveryThreeSecondsItStaysQuiet() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it), automatic = true, displacementL = 3.0f) }
        val t = everyThreeSeconds("D")
        r.feed(120) { RuleInput(idle(it, map = 46f).copy(rpm = 657, mafGs = 5.48f), t = t(it), automatic = true, displacementL = 3.0f) }
        assertFalse(r.ids().contains("idleMap"))
        assertFalse(r.ids().contains("idleMaf"))
    }

    // ---- the fuel regulator: a referenced rail taken for a fixed one by the first tip-in after a long idle

    @Test fun aLaggingRailSampleAtTheFirstTipInDoesNotMakeTheRegulatorFixed() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        // a referenced regulator: 3.0 bar over the manifold; a minute of idle at −0.6 bar
        r.feed(60) { RuleInput(idle(it), box = BoxInput(fuelBar = 2.4f)) }
        // the tip-in: the ECU's MAP is up 30 kPa, the box's rail sample still the idle one (box and ECU are read apart)
        r.now += 500; r.a.process(RuleInput(cruise(r.now, map = 65f), box = BoxInput(fuelBar = 2.4f)))
        r.feed(30) { RuleInput(cruise(it, map = 65f), box = BoxInput(fuelBar = 2.7f)) }
        // later the pump weakens: 2.2 bar over the manifold at idle
        r.feed(40) { RuleInput(idle(it), box = BoxInput(fuelBar = 1.6f)) }
        assertTrue(r.ids().contains("fuelDp"))
        assertTrue(r.text("fuelDp").contains("ниже"))
    }

    @Test fun anotherCarOrTheDemoStartsTheRegulatorOver() {
        val r = Run()
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        // a returnless car (or the demo's box): the rail fixed whatever the manifold does
        var k = 0
        r.feed(60) { t -> val map = if (k++ % 20 < 10) 85f else 30f; RuleInput(cruise(t, map), box = BoxInput(fuelBar = 3.0f)) }
        // guard.reset(): another ROM, the demo started or ended
        r.a.reset()
        r.now += 3600_000L
        r.feed(6 * 60) { RuleInput(cruise(it)) }
        // this car's referenced rail with a weak pump: 1.6 bar at −0.6 bar of manifold is 2.2 over it
        r.feed(40) { RuleInput(idle(it), box = BoxInput(fuelBar = 1.6f)) }
        assertTrue(r.ids().contains("fuelDp"))
        assertTrue(r.text("fuelDp").contains("ниже"))
    }
}
