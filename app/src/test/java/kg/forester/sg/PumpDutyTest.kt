package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A-04: the fuel pump duty (SSM P47) at its top on full boost with a lean mixture: the pump doesn't keep up. */
class PumpDutyTest {
    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun ids() = said.map { it.first }.toSet()
    }

    private fun cruise(t: Long) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = 55f, afCorrPct = if ((t / 500) % 2 == 0L) 1.5f else -1.2f,
        afLearnPct = 2.3f, lambda = 1f,
    )

    /** Full throttle at 4500 rpm and [gauge] kPa of boost, the mixture at [lambda]. */
    private fun pull(t: Long, gauge: Float, lambda: Float, thr: Float = 100f) = cruise(t).copy(
        rpm = 4500, throttlePct = thr, mapKpa = 95f + gauge, mafGs = 4500 * (1.2f + gauge / 100f) / 60f, injPwMs = 9f, lambda = lambda, afCorrPct = 0f,
    )

    private fun run(duty: Float?, lambda: Float, gauge: Float = 80f, thr: Float = 100f, turbo: Boolean = true) = Run().also { r ->
        r.feed(6 * 60) { RuleInput(cruise(it), turbo = turbo, iam = 1f) }
        r.feed(4) { RuleInput(pull(it, gauge, lambda, thr), turbo = turbo, iam = 1f, fuelPumpPct = duty) }
    }

    @Test fun aPumpAtItsTopWithALeanMixtureIsAnInfo() {
        val r = run(100f, 0.90f)
        val said = r.said.last { it.first == "fuelPump" }
        assertEquals(Alerts.Level.INFO, said.second)
        assertTrue(said.third, said.third.startsWith("Топливный насос на пределе: ЭБУ держит его на 100 %"))
    }

    @Test fun quietWhenTheMixtureIsRichEnoughOrThePumpHasRoom() {
        // a pump module running it at 100 % on boost by design, the mixture where a turbo wants it
        assertFalse(run(100f, 0.80f).ids().contains("fuelPump"))
        assertFalse(run(80f, 0.90f).ids().contains("fuelPump"))
        assertFalse(run(null, 0.90f).ids().contains("fuelPump"))
    }

    @Test fun onlyOnFullBoost() {
        // part throttle on a little boost runs λ 1 in closed loop: no «lean» there
        assertFalse(run(100f, 1.0f, gauge = 20f, thr = 50f).ids().contains("fuelPump"))
        assertFalse(run(100f, 0.90f, gauge = 30f).ids().contains("fuelPump"))
        assertFalse(run(100f, 0.90f, thr = 60f).ids().contains("fuelPump"))
        assertFalse(run(100f, 0.90f, turbo = false).ids().contains("fuelPump"))
    }

    @Test fun theGuardReadsP47OnTurboCarsOnly() {
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue(guard.contains("""pick("fpDuty", "P47")?.takeIf { Repo.carTurbo.value && !byHand(it) }"""))
        assertTrue(guard.contains("""fuelPumpPct = side("fpDuty")?.takeIf { it in 0f..100.5f }"""))
        val kinds = File("src/main/java/kg/forester/sg/data/AlertKinds.kt").readText()
        assertTrue(kinds.contains("AlertKind(\"fuelPump\", BOOST"))
    }
}
