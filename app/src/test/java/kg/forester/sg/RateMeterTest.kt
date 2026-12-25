package kg.forester.sg

import kg.forester.sg.service.Pauses
import kg.forester.sg.service.RateLook
import kg.forester.sg.service.RateMeter
import kg.forester.sg.service.RateText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RateMeterTest {
    /** [m] ticked every [step] ms from [from] for [ms]; the time of the last tick. */
    private fun run(m: RateMeter, step: Long, ms: Long, from: Long = 1_000L): Long {
        var t = from
        while (t + step <= from + ms) { m.tick(t); t += step }
        m.tick(t)
        return t
    }

    @Test
    fun evenAnswersAreCounted() {
        for ((step, text) in listOf(80L to "12,5 в секунду", 250L to "4,0 в секунду", 1000L to "1,0 в секунду", 2800L to "раз в 2,8 с")) {
            val m = RateMeter()
            val end = run(m, step, 50_000L)
            val r = m.look(end + step / 2)
            assertEquals(1000.0 / step, r.perSecond!!, 0.01)
            assertEquals("at $step ms", 0, r.pauses)
            assertEquals(text, RateText.rate(r))
            assertEquals("нет", RateText.pauses(r))
        }
    }

    @Test
    fun aHoleCountsOnceWithItsLength() {
        val m = RateMeter()
        val a = run(m, 80L, 20_000L)
        val b = run(m, 80L, 20_000L, a + 2_600L)
        val r = m.look(b + 40)
        assertEquals(1, r.pauses)
        assertEquals(2_600L, r.longestMs)
        assertEquals("1, самая длинная 2,6 с", RateText.pauses(r))
        // a minute later it is no pause of the last minute
        val c = run(m, 80L, 61_000L, b + 80)
        assertEquals(0, m.look(c).pauses)
    }

    @Test
    fun aHoleInTheLastSecondsLowersTheRate() {
        val m = RateMeter()
        val a = run(m, 100L, 20_000L)
        val b = run(m, 100L, 4_000L, a + 5_000L)
        val r = m.look(b)
        assertTrue("${r.perSecond}", r.perSecond!! < 6.0)
    }

    @Test
    fun silenceLowersTheRateAndThenIsSaid() {
        val m = RateMeter()
        val end = run(m, 80L, 30_000L)
        val usual = m.look(end).perSecond!!
        val quiet = m.look(end + 2_500L)
        assertTrue(quiet.perSecond!! < usual * 0.8)
        // the silence going on is a pause already
        assertEquals(1, quiet.pauses)
        assertEquals(2_500L, quiet.longestMs)
        assertEquals("нет ответа 12 с", RateText.rate(m.look(end + 12_000L)))
        // the ignition has been off for longer than the meter looks back
        assertEquals(RateLook(), m.look(end + 61_000L))
        assertEquals("—", RateText.rate(m.look(end + 61_000L)))
        assertEquals("—", RateText.pauses(m.look(end + 61_000L)))
    }

    @Test
    fun aStopIsNoPause() {
        val m = RateMeter()
        val a = run(m, 80L, 30_000L)
        // ten minutes with the ignition off
        val b = run(m, 80L, 5_000L, a + 600_000L)
        val r = m.look(b)
        assertEquals(0, r.pauses)
        assertEquals(12.5, r.perSecond!!, 0.01)
    }

    @Test
    fun tooFewAnswersSayNothingYet() {
        val m = RateMeter()
        assertEquals("—", RateText.rate(m.look(5L)))
        m.tick(1_000L); m.tick(1_080L)
        assertNull(m.look(1_100L).perSecond)
        assertEquals("измеряю…", RateText.rate(m.look(1_100L)))
        assertEquals("измеряю…", RateText.pauses(m.look(1_100L)))
        m.tick(1_160L)
        assertNotNull(m.look(1_170L).perSecond)
        m.reset()
        assertEquals(RateLook(), m.look(1_200L))
    }

    @Test
    fun theRingRunsOver() {
        val m = RateMeter(size = 64)
        val end = run(m, 50L, 50_000L)
        val r = m.look(end)
        assertEquals(20.0, r.perSecond!!, 0.01)
        assertEquals(64, r.answers)
        assertEquals(0, r.pauses)
    }

    @Test
    fun aClockThatWentBackStartsOver() {
        val m = RateMeter()
        run(m, 80L, 5_000L, 100_000L)
        m.tick(10L)
        assertEquals(1, m.look(20L).answers)
    }

    @Test
    fun theGearboxIsAskedRarely() {
        val m = RateMeter(64, 600_000L)
        val end = run(m, 5_000L, 60_000L)
        assertEquals("раз в 5 с", RateText.gearbox(m.look(end + 1_000L)))
        // left alone on purpose while no card shows it: an old value, not a failure
        assertEquals("ответ 40 с назад", RateText.gearbox(m.look(end + 40_000L)))
        assertEquals("ответ 4 мин назад", RateText.gearbox(m.look(end + 250_000L)))
        assertEquals("—", RateText.gearbox(m.look(end + 700_000L)))
    }

    // ---- a log read back ----

    private fun times(step: Double, seconds: Double, hole: Pair<Double, Double>? = null): DoubleArray {
        val out = ArrayList<Double>()
        var i = 0
        while (i * step < seconds) {
            val t = i * step
            if (hole == null || t <= hole.first || t >= hole.second) out += t
            i++
        }
        return out.toDoubleArray()
    }

    @Test
    fun aLogWithoutPauses() {
        for (step in listOf(0.08, 0.25, 1.0)) {
            val r = Pauses.of(times(step, 120.0))!!
            assertEquals(1 / step, r.perSecond, 0.01)
            assertEquals("at $step s", 0, r.pauses)
        }
        assertEquals("12,5 строк/с · без пауз", RateText.log(Pauses.of(times(0.08, 60.0))!!))
        assertEquals("строка раз в 2 с · без пауз", RateText.log(Pauses.of(times(2.0, 60.0))!!))
    }

    @Test
    fun aLogWithAHole() {
        val r = Pauses.of(times(0.1, 60.0, 20.0 to 22.6))!!
        assertEquals(1, r.pauses)
        assertEquals(2.6, r.longestS, 0.001)
        assertEquals(1.0, r.limitS, 0.001)
        assertEquals("10,0 строк/с · паузы: 1, до 2,6 с", RateText.log(r))
        // the same rule on the float seconds of the log viewer
        val f = times(0.1, 60.0, 20.0 to 22.6).let { d -> FloatArray(d.size) { d[it].toFloat() } }
        assertEquals(1, Pauses.of(f)!!.pauses)
    }

    @Test
    fun aLogThatCannotTell() {
        assertNull(Pauses.of(DoubleArray(0)))
        assertNull(Pauses.of(doubleArrayOf(0.0, 1.0)))
        // another program's file with a clock of whole seconds: ten rows with one time
        assertNull(Pauses.of(DoubleArray(100) { (it / 10).toDouble() }))
    }
}
