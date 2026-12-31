package kg.forester.sg

import kg.forester.sg.ssm.EcuInit
import kg.forester.sg.ssm.TcuLearn
import kg.forester.sg.ssm.TcuLearn.Note
import kg.forester.sg.ssm.TcuLearn.Seen
import kg.forester.sg.ssm.TcuLearn.Step
import kg.forester.sg.ssm.TcuParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The helper through Subaru's learning of the transmission: it goes on only on what the car shows. */
class Beta51LearnTest {
    private var now = 1_000_000L
    private val w = TcuLearn()

    /** The same picture for [ms], looked at three times a second. */
    private fun hold(ms: Long, s: Seen) { val to = now + ms; while (now < to) { w.see(s, now); now += 300 }; w.see(s, now) }

    private fun lever(range: String?, ms: Long = 5_000) = hold(ms, Seen(true, range, 0, 0f))

    private fun toLever() {
        w.next(); w.next()
        assertEquals(Step.OFF, w.step)
        hold(32_000, Seen(false)); assertEquals(Step.ON, w.step)
        w.see(Seen(true, "R", 0, 0f), now); assertEquals(Step.P, w.step)
    }

    @Test fun theWholeWay() {
        toLever()
        // the lever still in R, where the ignition was turned off: P is awaited, nothing is wrong
        lever("R"); assertEquals(Step.P, w.step); assertNull(w.note)
        for ((at, then) in listOf("P/N" to Step.R, "R" to Step.N, "P/N" to Step.D, "D" to Step.N2, "P/N" to Step.GAS)) { lever(at); assertEquals(then, w.step) }
        hold(600, Seen(true, "P/N", 0, 45f)); assertEquals(Step.GAS, w.step)
        hold(600, Seen(true, "P/N", 0, 99f)); assertTrue(w.gasFloored)
        hold(600, Seen(true, "P/N", 0, 40f)); assertEquals(Step.GAS, w.step)
        hold(600, Seen(true, "P/N", 0, 2f)); assertEquals(Step.START, w.step)
        hold(600, Seen(true, "P/N", 900, 2f)); assertEquals(Step.DRIVE, w.step)
        hold(600, Seen(true, "D", 800, 2f)); assertEquals(Step.LEARNING, w.step)
        // only the driver sees the lamp
        hold(60_000, Seen(true, "D", 800, 2f)); assertEquals(Step.LEARNING, w.step)
        w.next(); assertEquals(Step.FINISH, w.step); w.next(); assertEquals(Step.FINISH, w.step)
    }

    @Test fun aPositionCountsAfterMoreThanThreeSeconds() {
        toLever()
        lever("P/N", 2_700); assertEquals(Step.P, w.step); assertEquals(2, w.leftS(now))
        lever("P/N", 1_500); assertEquals(Step.R, w.step); assertNull(w.leftS(now))
        lever("R", 2_700); lever(null, 300)
        lever("R", 2_700); assertEquals("counted anew after a break", Step.R, w.step)
    }

    @Test fun aWrongPositionStartsTheLeverAgain() {
        toLever(); lever("P/N"); lever("R")
        lever("P/N"); lever("P/N"); assertEquals("N and P are one to the unit", Step.D, w.step)
        lever("3", 300); assertEquals(Step.P, w.step); assertEquals(Note.ORDER, w.note)
        lever("P/N"); assertEquals(Step.R, w.step); assertNull(w.note)
    }

    @Test fun theIgnitionBackTooEarlyIsWaitedForAgain() {
        w.next(); w.next()
        hold(10_000, Seen(true, "R", 0, 0f)); assertNull("still on", w.leftS(now))
        hold(12_000, Seen(false)); assertEquals(19, w.leftS(now))
        w.see(Seen(true, "R", 0, 0f), now); assertEquals(Step.OFF, w.step); assertEquals(Note.EARLY, w.note); assertNull(w.leftS(now))
        now += 300; hold(32_000, Seen(false)); assertEquals(Step.ON, w.step); assertNull(w.note)
    }

    /** A head unit that sleeps with the ignition off sees no silence of the line, only a hole in time. */
    @Test fun aSleepingHeadUnitCountsTheTimeItSlept() {
        w.next(); w.next()
        hold(3_000, Seen(true, "R", 900, 0f))
        now += 40_000; w.see(Seen(true, null, null, null), now); assertEquals(Step.ON, w.step)
        val short = TcuLearn().apply { next(); next(); see(Seen(true, "R", 0, 0f), 1_000); see(Seen(true, "R", 0, 0f), 13_000) }
        assertEquals(Step.OFF, short.step); assertEquals(Note.EARLY, short.note)
    }

    @Test fun anEngineStartedTooEarlyGoesBackToTheIgnition() {
        toLever(); lever("P/N"); lever("R")
        w.see(Seen(true, "P/N", 850, 0f), now); assertEquals(Step.OFF, w.step); assertEquals(Note.ENGINE, w.note)
    }

    @Test fun onlyWhatTheUnitListsIsRead() {
        fun init(vararg bits: Pair<Int, Int>) = EcuInit("A01B00", "D3A0C04007", ByteArray(48).also { c -> bits.forEach { (i, b) -> c[i - 8] = (c[i - 8].toInt() or (1 shl b)).toByte() } })
        assertArrayEquals(intArrayOf(TcuParams.RANGE, TcuParams.ATF_NEW), TcuLearn.addresses(init(17 to 1, 16 to 6)))
        assertArrayEquals(intArrayOf(TcuParams.RANGE, TcuParams.ATF_OLD), TcuLearn.addresses(init(16 to 6)))
        assertArrayEquals(intArrayOf(TcuParams.RANGE), TcuLearn.addresses(init()))
    }
}
