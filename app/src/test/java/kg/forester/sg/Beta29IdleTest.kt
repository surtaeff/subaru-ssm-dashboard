package kg.forester.sg

import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.IdleCheck
import kg.forester.sg.service.IdleSample
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ui.idleProgress
import kg.forester.sg.ui.idleSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «Проверка»: when the idle is measured, and what it says it waits for. */
class Beta29IdleTest {
    private class Run {
        var idle: IdleSample? = null
        var check: IdleCheck? = null
        val a = Analyzer(MemoryRuleStore(), { _, _, _, _ -> }) { idle = it }.also { it.onCheck = { c -> check = c } }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 5) { now += 200; a.process(input(now)) } }
    }

    /** MM4VK3FK's idle: a throttle by wire at 3.9 % with the pedal released. */
    private fun idle(t: Long, c: Int = 88, thr: Float = 3.9f, pedal: Float? = 0f, rpm: Int = 700, speed: Int = 0) = EcuSnapshot(
        timeMs = t, coolantC = c, rpm = rpm, speedKmh = speed, timingDeg = 14f, intakeC = 25, mafGs = 2.9f, throttlePct = thr, pedalPct = pedal,
        batteryV = 14.1f, injPwMs = 1.9f, atmKpa = 95f, mapKpa = 33f, afCorrPct = 0.8f, afLearnPct = 2.3f, lambda = 1f)

    @Test fun aThrottleByWireAtFourPercentIsIdle() {
        val r = Run()
        r.feed(7 * 60) { RuleInput(idle(it)) }
        assertNotNull("never measured until beta29", r.idle)
        assertEquals(2.9f, r.idle!!.values.getValue("maf"), 0.05f)
    }

    @Test fun releasedGoesByThePedalFirst() {
        assertTrue(IdleCheck.released(idle(0)))
        assertFalse("the foot on the gas", IdleCheck.released(idle(0, thr = 6f, pedal = 9f)))
        assertTrue("no pedal from this ECU", IdleCheck.released(idle(0, thr = 4f, pedal = null)))
        assertFalse(IdleCheck.released(idle(0, thr = 8f, pedal = null)))
        // over OBD-II the throttle rests at 15 % and the pedal's sensor too: by the opening then
        assertTrue(IdleCheck.released(idle(0, thr = 15f, pedal = 15f).copy(openingPct = 0.5f)))
    }

    @Test fun withTheScreenOpenTwoMinutesAreEnough() {
        val r = Run()
        r.a.checkOpen = true
        r.feed(60) { RuleInput(idle(it)) }
        assertNull(r.idle)
        val c = r.check!!
        assertTrue("${c.runLeftS}", c.runLeftS in 58..61)
        assertTrue(idleSteps(c).any { !it.ok && "После запуска ещё" in it.text })
        r.feed(75) { RuleInput(idle(it)) }
        assertTrue("${r.check}", r.check!!.ready && r.check!!.averagedS in 12..16)
        assertEquals("Идёт замер: ${r.check!!.averagedS} из 30 с", idleProgress(r.check!!).first)
        r.feed(20) { RuleInput(idle(it)) }
        assertNotNull(r.idle)
    }

    /** With the screen closed the rules keep their five minutes. */
    @Test fun inTheBackgroundItTakesFive() {
        val r = Run()
        r.feed(4 * 60) { RuleInput(idle(it)) }
        assertNull(r.idle)
        assertNull("nobody looks", r.check)
        r.feed(2 * 60) { RuleInput(idle(it)) }
        assertNotNull(r.idle)
    }

    @Test fun itSaysWhatIsMissing() {
        val r = Run()
        r.a.checkOpen = true
        fun open() = idleSteps(r.check!!).filter { !it.ok }.map { it.text }
        r.feed(150) { RuleInput(idle(it, c = 71)) }
        assertEquals(listOf("Прогрев: 71° из 80°"), open())
        r.feed(5) { RuleInput(idle(it), automatic = true, parkOrNeutral = false) }
        assertEquals(listOf("Переведите селектор в N или P"), open())
        r.feed(5) { RuleInput(idle(it, rpm = 2200, thr = 14f, pedal = 12f)) }
        assertEquals(listOf("Отпустите газ, обороты должны упасть до холостых"), open())
        r.feed(5) { RuleInput(idle(it, speed = 20)) }
        assertEquals(listOf("Остановитесь"), open())
        r.feed(5) { RuleInput(idle(it), automatic = true, parkOrNeutral = true, ac = true) }
        assertEquals(emptyList<String>(), open())
        assertTrue(r.check!!.acOn)
        assertTrue(idleProgress(r.check!!).first.startsWith("Холостые установятся: ещё 1"))
        assertEquals("Замер начнётся сам, когда всё готово", idleProgress(r.check!!.copy(standing = false)).first)
    }
}
