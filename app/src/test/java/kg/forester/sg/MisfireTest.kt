package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.MisfireWatch
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ECU's misfire counters per cylinder, the MAF at the top of its scale, an H6's two banks apart. */
class MisfireTest {
    /** The rules with a sink that keeps each alert's cooldown, as Alerts does. */
    private class Run {
        val said = ArrayList<Triple<String, String, Alerts.Level>>()
        private val last = HashMap<String, Pair<Long, Alerts.Level>>()
        var now = 1_000_000_000L
        // as Alerts.raise: a worse level gets through the cooldown
        val a = Analyzer(MemoryRuleStore(), { id, text, level: Alerts.Level, cooldown: Long ->
            if (last[id]?.let { (t, was) -> now - t < cooldown && level <= was } != true) { last[id] = now to level; said += Triple(id, text, level) }
        }) { }
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 2) { now += 500; a.process(input(now)) } }
        fun said(id: String) = said.filter { it.first == id }
    }

    private fun idle(t: Long, c: Int = 90) = EcuSnapshot(
        timeMs = t, coolantC = c, rpm = 750, speedKmh = 0, timingDeg = 15f, intakeC = 25, mafGs = 2.6f, throttlePct = 0f,
        batteryV = 14.1f, injPwMs = 2.4f, atmKpa = 95f, mapKpa = 33f, afCorrPct = 0f, afLearnPct = 1f, lambda = 1f,
    )

    /** A minute at idle with the counters at [counts] (by the half-second sample). */
    private fun run(c: Int = 90, before: List<Int?> = listOf(0, 0, 0, 0), counts: (Int) -> List<Int?>): Run {
        val r = Run()
        var i = 0
        r.feed(60) { RuleInput(idle(it, c), misfires = before) }
        r.feed(60) { RuleInput(idle(it, c), misfires = counts(i++)) }
        return r
    }

    @Test fun oneCylinderAloneIsItsPlugOrCoil() {
        // cylinder 2 counts up to 7 within the minute, the rest stay at 0
        // 20 in a minute at 750 rpm: 1.3 % of its 1500 ignitions
        val r = run { i -> listOf(0, minOf(20, i / 5), 0, 0) }
        val s = r.said("misfire").filter { it.third != Alerts.Level.INFO }
        assertEquals(1, s.size)
        assertEquals(Alerts.Level.WARN, s[0].third)
        assertTrue(s[0].second.contains("цилиндре 2"))
    }

    @Test fun allOfThemTogetherIsWhatTheyShare() {
        val r = run { i -> List(4) { minOf(6, i / 15) } }
        val s = r.said("misfire").filter { it.third != Alerts.Level.INFO }
        assertEquals(1, s.size)
        assertEquals(Alerts.Level.WARN, s[0].third)
    }

    /** beta28 audit, 15: 7 a minute at idle is 0.5 %, under the 1 % the factory sets its code at. */
    @Test fun aFewAMinuteAreOnlyRemarked() {
        val one = run { i -> listOf(0, minOf(7, i / 10), 0, 0) }.said("misfire")
        assertEquals(listOf(Alerts.Level.INFO), one.map { it.third })
        assertTrue(one[0].second, one[0].second.startsWith("Редкие пропуски зажигания в цилиндре 2"))
        assertEquals(listOf(Alerts.Level.INFO), run { i -> List(4) { minOf(3, i / 15) } }.said("misfire").map { it.third })
    }

    /** A cylinder that doesn't fire at all, at idle and at 3000 rpm: a warning within seconds. */
    @Test fun aDeadCylinderIsAWarningWithinSeconds() {
        for (rpm in listOf(750, 3000)) {
            val r = Run()
            r.feed(60) { RuleInput(idle(it).copy(rpm = rpm), misfires = listOf(0, 0, 0, 0)) }
            var n = 0f
            r.feed(6) { n += rpm / 240f; RuleInput(idle(it).copy(rpm = rpm), misfires = listOf(0, 0, n.toInt() % 256, 0)) }
            assertTrue("$rpm rpm", r.said("misfire").any { it.third == Alerts.Level.WARN && it.second.contains("цилиндре 3") })
        }
        // a counter that gives only forty of them in a fast minute
        val few = Run()
        few.feed(60) { RuleInput(idle(it).copy(rpm = 3000), misfires = listOf(0, 0, 0, 0)) }
        var i = 0
        few.feed(60) { RuleInput(idle(it).copy(rpm = 3000), misfires = listOf(0, i++ / 3, 1, 0)) }
        assertTrue(few.said("misfire").any { it.third == Alerts.Level.WARN })
    }

    @Test fun aCounterStartingOverIsNoMisfire() {
        // 12 for a while, then 0: a reset, not misfires
        val r = run(before = listOf(12, 0, 0, 0)) { i -> listOf(if (i < 40) 12 else 0, 0, 0, 0) }
        assertTrue(r.said("misfire").isEmpty())
    }

    @Test fun aColdEngineIsLeftAlone() {
        assertTrue(run(c = 30) { i -> listOf(0, i / 5, 0, 0) }.said("misfire").isEmpty())
    }

    @Test fun theWatchCountsOnlyRises() {
        val w = MisfireWatch()
        assertEquals(MisfireWatch.Verdict.NONE, w.feed(listOf(3, 3, 3, 3), 0).verdict)
        assertEquals(MisfireWatch.Verdict.NONE, w.feed(listOf(0, 3, 3, 3), 500).verdict)
        val r = w.feed(listOf(0, 3, 3, 9), 1000)
        assertEquals(MisfireWatch.Verdict.ONE, r.verdict)
        assertEquals(4, r.cylinder)
        // a minute later it is forgotten
        assertEquals(MisfireWatch.Verdict.NONE, w.feed(listOf(0, 3, 3, 9), 70_000).verdict)
        // a missing reading is no rise
        assertEquals(MisfireWatch.Verdict.NONE, w.feed(listOf(null, 3, 3, 9), 71_000).verdict)
    }

    @Test fun anH6WithOneBankLean() {
        fun cruise(t: Long) = idle(t).copy(rpm = 2500, speedKmh = 80, throttlePct = 15f, mafGs = 18f, mapKpa = 55f, injPwMs = 3.2f, afCorrPct = 12f)
        val h6 = Run()
        h6.feed(6 * 60) { RuleInput(cruise(it).copy(afCorrPct = 1f), afCorr2Pct = 1f) }
        h6.feed(70) { RuleInput(cruise(it), afCorr2Pct = -2f) }
        val s = h6.said("bankSplit")
        assertEquals(1, s.size)
        assertTrue(s[0].second.contains("1-3-5"))
        // half a minute is a transient, not a bank apart
        val short = Run()
        short.feed(6 * 60) { RuleInput(cruise(it).copy(afCorrPct = 1f), afCorr2Pct = 1f) }
        short.feed(30) { RuleInput(cruise(it), afCorr2Pct = -2f) }
        assertTrue(short.said("bankSplit").isEmpty())
        // a four (no second bank read) says nothing
        val ej = Run()
        ej.feed(6 * 60 + 70) { RuleInput(cruise(it)) }
        assertTrue(ej.said("bankSplit").isEmpty())
    }

    @Test fun theMafAtItsCeilingUnderLoad() {
        fun pull(t: Long) = idle(t).copy(rpm = 5000, speedKmh = 90, throttlePct = 100f, mafGs = 160f, mapKpa = 220f)
        val r = Run()
        r.feed(6 * 60) { RuleInput(idle(it)) }
        r.feed(1) { RuleInput(pull(it), mafV = 4.96f) }
        assertEquals(1, r.said("mafMax").size)
        // at idle 4.96 V is a wiring fault for another rule, not a MAF out of range
        val q = Run()
        q.feed(60) { RuleInput(idle(it), mafV = 4.96f) }
        assertTrue(q.said("mafMax").isEmpty())
        // a short spike is not it
        val s = Run()
        s.feed(1) { RuleInput(pull(it), mafV = 3.9f) }
        s.now += 500; s.a.process(RuleInput(pull(s.now), mafV = 4.96f))
        s.feed(1) { RuleInput(pull(it), mafV = 3.9f) }
        assertFalse(s.said("mafMax").isNotEmpty())
    }
}
