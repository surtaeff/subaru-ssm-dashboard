package kg.forester.sg

import kg.forester.sg.ui.Smooth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * beta28: a needle is told of a reading only when the value has changed. A change after a steady value has to show at once,
 * at any pace of the link, and no change of pace may throw the needle past the readings (ui-speed.md, finding 3).
 */
class Beta28UiNeedleTest {
    private val second = 1_000_000_000L
    private val span = 8000f

    /** A needle on readings [hz] a second of [value] (by the reading's number) for [seconds], drawn at 60 Hz; [each] after every frame with the time in ms. */
    private fun drive(hz: Int, seconds: Float, value: (Int) -> Float, each: (Long, Smooth) -> Unit) {
        val s = Smooth(value(0), span)
        s.sample(value(0), second)
        var last = value(0)
        var next = 1
        var frame = 0
        while (frame < seconds * 60) {
            frame++
            val ms = frame * 1000L / 60
            while (next * 1000L / hz <= ms) {
                val v = value(next)
                // as rememberSmooth's snapshotFlow: only a change is told
                if (v != last) s.sample(v, second + next * second / hz)
                last = v
                next++
            }
            s.step(1f / 60)
            each(ms, s)
        }
    }

    @Test fun aStepAfterASteadyValueShowsWithin300Ms() {
        for (hz in listOf(2, 4, 7, 12, 15)) for (share in listOf(0.05f, 0.2f, 0.29f, 0.5f)) {
            val at = 5 * hz
            var there = -1L
            drive(hz, 8f, { if (it < at) 1000f else 1000f + span * share }) { ms, s ->
                if (there < 0 && s.value.floatValue >= 1000f + span * share * 0.9f) there = ms
            }
            val took = there - at * 1000L / hz
            assertTrue("$hz a second, ${share * 100} % of the scale: $took ms", there > 0 && took <= 300)
        }
    }

    @Test fun aSmallJitterBeforeTheStepDoesNotSlowIt() {
        for (hz in listOf(2, 7, 15)) {
            val at = 5 * hz
            var there = -1L
            drive(hz, 8f, { if (it < at) 2000f + (it * 7 % 5 - 2) * 10f else 3600f }) { ms, s ->
                if (there < 0 && s.value.floatValue >= 3440f) there = ms
            }
            val took = there - at * 1000L / hz
            assertTrue("$hz a second: $took ms", there > 0 && took <= 300)
        }
    }

    @Test fun aJumpWithAReadingALittleHigherAfterItDoesNotOvershoot() {
        // up to beta27: 2000 to 6000 rpm, then 6010, went to about 6330
        for (hz in listOf(4, 7, 12, 15)) {
            val at = 5 * hz
            var top = 0f
            drive(hz, 8f, { if (it < at) 2000f else if (it == at) 6000f else 6010f }) { _, s -> top = maxOf(top, s.value.floatValue) }
            assertTrue("$hz a second: $top", top <= 6010.01f)
        }
    }

    @Test fun aRampStaysSmooth() {
        // the revs climbing 1000 a second: no stop between two readings
        for (hz in listOf(2, 4, 7, 12)) {
            var least = Float.MAX_VALUE
            var last = 0f
            drive(hz, 6f, { 1000f + 1000f * it / hz }) { ms, s ->
                val x = s.value.floatValue
                if (ms > 3000) least = minOf(least, x - last)
                last = x
            }
            // 16.7 rpm a frame on the average
            assertTrue("$hz a second: a frame of $least rpm", least > 3f)
        }
    }

    @Test fun whateverComesItNeverLeavesTheReadings() {
        val steps = longArrayOf(1, 64, 83, 144, 250, 500, 1000, 2000)
        for (seed in 0 until 400) {
            val r = java.util.Random(seed.toLong())
            val s = Smooth(1000f, span)
            var now = second
            s.sample(1000f, now)
            var hi = 1000f
            var lo = 1000f
            var reading = 1000f
            repeat(60) {
                val by = when (r.nextInt(10)) { in 0..4 -> 60f; in 5..7 -> 1500f; else -> 6000f }
                reading = (reading + (r.nextFloat() * 2 - 1) * by).coerceIn(0f, span)
                now += steps[r.nextInt(steps.size)] * 1_000_000L
                s.sample(reading, now)
                hi = maxOf(hi, reading); lo = minOf(lo, reading)
                repeat(intArrayOf(0, 1, 2, 5, 8, 30)[r.nextInt(6)]) {
                    s.step(1f / 60)
                    val x = s.value.floatValue
                    assertTrue("seed $seed: $x outside $lo..$hi", x in lo - 0.05f..hi + 0.05f)
                }
            }
            // and it comes to rest on the last one
            repeat(600) { s.step(1f / 60) }
            assertEquals(reading, s.value.floatValue, 0f)
        }
    }
}
