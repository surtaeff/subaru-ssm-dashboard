package kg.forester.sg

import kg.forester.sg.data.BoxPresets
import kg.forester.sg.data.BoxReading
import kg.forester.sg.data.BoxSlot
import kg.forester.sg.data.SensorBox
import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.BoxInput
import kg.forester.sg.service.FuelRegulator
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.MisfireWatch
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.DeadValue
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

    @Test fun aRegulatorOnceSureStaysWhatItIs() {
        val reg = FuelRegulator()
        repeat(100) { reg.feed(-0.6f, 2.4f); reg.feed(-0.3f, 2.7f) }
        assertEquals(FuelRegulator.Kind.REFERENCED, reg.kind)
        // later the pump gives up and the rail sits at 2.0 bar whatever the manifold: still a referenced system, so the
        // «low» warning (which a FIXED verdict would silence) keeps its say
        repeat(2000) { reg.feed(-0.6f, 2.0f); reg.feed(-0.3f, 2.0f) }
        assertEquals(FuelRegulator.Kind.REFERENCED, reg.kind)
    }

    // ---- an H6's banks: the one named is the one the ECU corrects more, lean or rich

    @Test fun theBankOffTheMarkIsTheOneNamed() {
        val rich2 = Run()
        rich2.feed(6 * 60) { RuleInput(cruise(it).copy(afCorrPct = 1f), afCorr2Pct = 1f) }
        // the second bank rich (a leaking injector there): the ECU takes 12 % off it, the first sits near its mark
        rich2.feed(70) { RuleInput(cruise(it).copy(afCorrPct = 2f), afCorr2Pct = -12f) }
        assertTrue(rich2.text("bankSplit"), rich2.text("bankSplit").contains("2-4-6"))
        assertTrue(rich2.text("bankSplit"), rich2.text("bankSplit").contains("богат"))
        val lean1 = Run()
        lean1.feed(6 * 60) { RuleInput(cruise(it).copy(afCorrPct = 1f), afCorr2Pct = 1f) }
        lean1.feed(70) { RuleInput(cruise(it).copy(afCorrPct = 12f), afCorr2Pct = -2f) }
        assertTrue(lean1.text("bankSplit"), lean1.text("bankSplit").contains("1-3-5"))
        assertTrue(lean1.text("bankSplit"), lean1.text("bankSplit").contains("бедн"))
    }

    // ---- misfires: one cylinder far ahead of the rest is that cylinder's, whatever the odd count elsewhere

    @Test fun aHeavyMisfireWithAStrayCountNextDoorIsStillOneCylinder() {
        val w = MisfireWatch()
        var t = 0L
        w.feed(listOf(0, 0, 0, 0), t)
        // cylinder 1 dead (40 in half a minute), cylinder 2 two counts the crank signal put on it
        var r = w.feed(listOf(0, 0, 0, 0), t)
        for (i in 1..60) { t += 500; r = w.feed(listOf(minOf(40, i), if (i > 30) 2 else 0, 0, 0), t) }
        assertEquals(MisfireWatch.Verdict.ONE, r.verdict)
        assertEquals(1, r.cylinder)
        // two cylinders well under way together stay «several»
        val both = MisfireWatch()
        both.feed(listOf(0, 0, 0, 0), 0)
        assertEquals(MisfireWatch.Verdict.SEVERAL, both.feed(listOf(6, 4, 0, 0), 500).verdict)
        // and one alone with a single count elsewhere is one, as before
        val one = MisfireWatch()
        one.feed(listOf(0, 0, 0, 0), 0)
        assertEquals(MisfireWatch.Verdict.ONE, one.feed(listOf(0, 5, 1, 0), 500).verdict)
    }

    // ---- a wastegate at 0 % off boost is a reading, not a dead byte

    @Test fun aWastegateAtZeroOnAGentleDriveStaysZero() {
        val d = DeadValue()
        var t = 0L
        // six minutes from idle to 2600 rpm, never on boost: the duty is a real 0 (it read «—» after five minutes)
        repeat(360) { i -> assertEquals(0f, d.feed(0f, if (i % 60 < 20) 800 else 2600, t, busy = false)); t += 1000 }
        assertFalse(d.dead)
        // the same 0 on boost too, five minutes on from idle: a byte this ROM doesn't fill
        repeat(360) { i -> d.feed(0f, if (i % 60 < 20) 800 else 3500, t, busy = i % 60 >= 20); t += 1000 }
        assertTrue(d.dead)
        // the revs alone still decide where no [busy] is given (the alternator, the pedal)
        val alt = DeadValue()
        repeat(360) { i -> alt.feed(0f, if (i % 60 < 20) 800 else 2600, i * 1000L) }
        assertTrue(alt.dead)
    }

    // ---- an absolute sensor's atmosphere taken off once

    private fun mapSlot(role: String, a: Float? = null, b: Float? = null): BoxSlot {
        BoxPresets.loadText(File("../hardware/sensorbox/sensors-catalog.json").readText())
        val s = BoxSlot.of("A0", BoxPresets.of("map_gm3")!!).copy(role = role)
        return s.copy(a = a ?: s.a, b = b ?: s.b)
    }

    @Test fun aMapPresetAsItComesIsAbsolute() {
        val s = mapSlot("emap")
        SensorBox.enabled.value = true
        SensorBox.slots.value = listOf(s)
        SensorBox.readings.value = mapOf("A0" to BoxReading(250f, null, ""))
        // 250 kPa absolute at the default 101.3 kPa of atmosphere: 1.49 bar over it
        assertEquals(1.487f, SensorBox.roleBar("emap")!!, 0.01f)
    }

    @Test fun aMapPresetSetUpByHandToReadOverTheAtmosphereIsNotTakenDownTwice() {
        // beta19 had no subtraction: an owner who wanted boost from a GM 3 bar set «0 В» to −100 by hand
        val s = mapSlot("emap", a = 1.1f - 101.3f)
        SensorBox.enabled.value = true
        SensorBox.slots.value = listOf(s)
        SensorBox.readings.value = mapOf("A0" to BoxReading(150f, null, ""))
        assertEquals(1.5f, SensorBox.roleBar("emap")!!, 0.01f)
    }
}
