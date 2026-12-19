package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.IdleSample
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.service.idleMafHigh
import kg.forester.sg.service.idleMapLimit
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuParams
import kg.forester.sg.ssm.TcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The factory idle figures are for N/P: an automatic standing in D loads the converter. Real logs: a 4EAT EJ20T idled
 * in D at 46–47 kPa (the rule's limit was 43), a 5EAT EZ30 at up to 45 kPa and 5.5 g/s in D against 31–32 kPa and
 * 4.6 g/s in P/N.
 */
class IdleGateTest {
    private class Run {
        val said = ArrayList<Triple<String, Alerts.Level, String>>()
        val idles = ArrayList<IdleSample>()
        val a = Analyzer(MemoryRuleStore(), { id, text, level, _ -> said += Triple(id, level, text) }) { idles += it }
        var now = 1_000_000_000L
        fun feed(seconds: Int, input: (Long) -> RuleInput) {
            repeat(seconds * 2) { now += 500; a.process(input(now)) }
        }
        fun ids() = said.map { it.first }.toSet()
    }

    private fun cruise(t: Long) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 2500, speedKmh = 80, timingDeg = 35f, intakeC = 25, mafGs = 18f, throttlePct = 15f,
        batteryV = 14.1f, injPwMs = 3.2f, atmKpa = 95f, mapKpa = 55f, afCorrPct = if ((t / 500) % 2 == 0L) 1.5f else -1.2f,
        afLearnPct = 2.3f, lambda = 1f,
    )

    private fun idle(t: Long, rpm: Int = 700, maf: Float = 2.8f, map: Float = 33f) =
        cruise(t).copy(rpm = rpm, speedKmh = 0, throttlePct = 0f, mafGs = maf, mapKpa = map)

    private fun tcu(t: Long, range: String?) = TcuSnapshot(timeMs = t, range = range, gear = 1)

    /** Six minutes of warm cruise in D, then [seconds] at idle with the selector at [range] (null: no transmission data). */
    private fun atIdle(range: String?, seconds: Int = 90, automatic: Boolean = true, litres: Float = 2.0f, ac: Boolean? = null,
                       snap: (Long) -> EcuSnapshot): Run = Run().also { r ->
        r.feed(6 * 60) { RuleInput(cruise(it), t = range?.let { _ -> tcu(it, "D") }, automatic = automatic, displacementL = litres) }
        r.feed(seconds) { RuleInput(snap(it), t = range?.let { g -> tcu(it, g) }, automatic = automatic, displacementL = litres, ac = ac) }
    }

    @Test fun aWarmAutomaticInDAt46kPaIsNoFault() {
        val r = atIdle("D") { idle(it, map = 46f) }
        assertFalse(r.ids().contains("idleMap"))
    }

    @Test fun theSamePressureInParkOrNeutralStillSpeaks() {
        assertTrue(atIdle("P/N") { idle(it, map = 46f) }.ids().contains("idleMap"))
        assertTrue(atIdle("N") { idle(it, map = 46f) }.ids().contains("idleMap"))
    }

    @Test fun anAutomaticWithoutTransmissionDataGetsTheDriveLimit() {
        assertFalse(atIdle(null) { idle(it, map = 46f) }.ids().contains("idleMap"))
        assertTrue(atIdle(null) { idle(it, map = 49f) }.ids().contains("idleMap"))
        // a manual keeps the factory 43
        assertTrue(atIdle(null, automatic = false) { idle(it, map = 46f) }.ids().contains("idleMap"))
        assertEquals(48f, idleMapLimit(true, null))
        assertEquals(43f, idleMapLimit(true, true))
        assertEquals(43f, idleMapLimit(false, null))
    }

    @Test fun theEz30InDIsNoAirFault() {
        // 5EAT EZ30 from the logs: 657 rpm, 5.48 g/s in D; 709 rpm, 4.64 g/s in P/N
        assertFalse(atIdle("D", litres = 3.0f) { idle(it, rpm = 657, maf = 5.48f, map = 39f) }.ids().contains("idleMaf"))
        assertFalse(atIdle("P/N", litres = 3.0f) { idle(it, rpm = 709, maf = 4.64f, map = 31f) }.ids().contains("idleMaf"))
    }

    @Test fun aSixGetsMoreRoomThanAFour() {
        assertEquals(1.8f, idleMafHigh(3.0f))
        assertEquals(1.7f, idleMafHigh(2.5f))
        // k = 1.75: too much for a 2.0, within reach of a 3.0
        val four = atIdle("P/N", litres = 2.0f) { idle(it, rpm = 700, maf = 1.75f * 0.00167f * 700 * 2.0f) }
        assertTrue(four.ids().contains("idleMaf"))
        val six = atIdle("P/N", litres = 3.0f) { idle(it, rpm = 700, maf = 1.75f * 0.00167f * 700 * 3.0f) }
        assertFalse(six.ids().contains("idleMaf"))
    }

    @Test fun theAcAddsAirOfItsOwn() {
        val maf = 1.75f * 0.00167f * 700 * 2.0f
        assertTrue(atIdle("P/N", ac = false) { idle(it, maf = maf) }.ids().contains("idleMaf"))
        assertFalse(atIdle("P/N", ac = true) { idle(it, maf = maf) }.ids().contains("idleMaf"))
    }

    @Test fun theIdleTableIsFilledInParkOrNeutralOnly() {
        assertTrue(atIdle("D") { idle(it) }.idles.isEmpty())
        assertFalse(atIdle("P/N") { idle(it) }.idles.isEmpty())
    }

    @Test fun anAvcsOffZeroIsJudgedInParkOrNeutralOnly() {
        assertFalse(atIdle("D") { idle(it).copy(avcsDeg = 8f) }.ids().contains("avcsIdle"))
        assertTrue(atIdle("P/N") { idle(it).copy(avcsDeg = 8f) }.ids().contains("avcsIdle"))
    }

    @Test fun theSelectorTellsParkOrNeutral() {
        fun pn(bits: Int): Boolean? =
            TcuParams.decode(intArrayOf(TcuParams.RANGE), byteArrayOf(bits.toByte()), 0L).parkOrNeutral
        // the 5EAT and several 4EATs leave the range byte at 0 in P and N (logs of 4E42504007, 2F0A367306, 2F04505406)
        assertEquals(true, pn(0x00))
        assertEquals(true, pn(0x01))
        assertEquals(false, pn(0x02))
        assertEquals(false, pn(0x04))
        assertEquals(false, pn(0x20))
        // two bits at once: no position
        assertNull(pn(0x06))
        assertNull(TcuSnapshot().parkOrNeutral)
    }

    @Test fun aShortTransmissionAnswerDoesNotThrow() {
        val t = TcuParams.decode(intArrayOf(TcuParams.ATF_NEW, TcuParams.GEAR, TcuParams.RANGE), byteArrayOf(140.toByte()), 0L)
        assertNotNull(t.atfC)
        assertNull(t.gear)
    }
}
