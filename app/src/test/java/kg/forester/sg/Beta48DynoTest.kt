package kg.forester.sg

import kg.forester.sg.service.DynoCalc
import kg.forester.sg.service.DynoSample
import kg.forester.sg.service.PerfCalc
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hump at 6400 of 2026-12-31: three frames beside a full read's hole, with nothing of the curve on the other side of it. */
class Beta48DynoTest {
    /** Wheel hp: up to 215 by 4200, 258 at 6000, down to 228 at 7500. */
    private fun truth(rpm: Double): Double {
        val p = listOf(1500.0 to 50.0, 2800.0 to 155.0, 4200.0 to 215.0, 6000.0 to 258.0, 7600.0 to 226.0)
        val i = p.indexOfLast { it.first <= rpm }.coerceIn(0, p.size - 2)
        val (a, b) = p[i] to p[i + 1]
        return a.second + (b.second - a.second) * (rpm - a.first) / (b.first - a.first)
    }

    /** A pull of a 1630 kg car, [ratio] rpm per km/h: [step] s a frame, the rpm 24 off, from 6 s on a full read every [every] s with its hole of 0.9 s. */
    private fun pull(ratio: Double, seed: Int, step: Double = 0.044, every: Double = 2.7): List<DynoSample> {
        val rnd = java.util.Random(seed.toLong()); val m = 1630.0
        val out = ArrayList<DynoSample>()
        var t = 0.0; var rpm = 1800.0; var next = 0.0; var hole = 6.0
        while (rpm < 7500) {
            val v = rpm / ratio / 3.6
            val a = (truth(rpm) * 735.5 / v - 0.5 * 1.2 * 0.85 * v * v - 0.015 * m * 9.81) / (m * PerfCalc.rotatingMass(rpm.toInt(), v))
            val up = a * 3.6 * ratio
            rpm += up * 0.002; t += 0.002
            if (t < next) continue
            if (t >= hole) {
                out += DynoSample((t * 1000).toLong() + 720, (rpm + up * 0.45).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + 0.885; hole = t + every
            } else {
                out += DynoSample((t * 1000).toLong(), (rpm + 24 * rnd.nextGaussian()).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + step
            }
        }
        return out
    }

    @Test fun theCurveGoesOnThroughAHole() = tells(0.044, 2.7, 0.065)

    /** The list with the mixture, timing, airflow and injectors in it: 52-60 ms a frame, and the full reads rarer. */
    @Test fun theWiderListTellsThePowerAsWell() = tells(0.060, 4.4, 0.085)

    /**
     * The revs of a high gear climb by 250 a second and sway by some 40 beside it: where a pull ends on the upward half of a
     * sway, half a window took the sway for power, and the last cell stood 8 % over its neighbours and was the peak.
     */
    @Test fun aSwayAtTheEndOfAHighGearIsNoPeak() {
        for (end in listOf(4400, 4850, 5300)) {
            val s = (0..end step 44).map { t ->
                val sway = 40 * kotlin.math.sin(2 * Math.PI * (t - end + 60) / 900.0)
                DynoSample(t.toLong(), (5600 + 0.25 * t + sway).toInt(), ((5600 + 0.25 * t) / 37.2).toInt().toFloat(), 100f, 100f)
            }
            val c = DynoCalc.curve(s, 1630f, 1f)
            val usual = c.map { it.hp }.sorted()[c.size / 2]
            assertTrue("$end ms: the last cell ${c.last()} beside $usual", c.last().hp < usual * 1.05f)
            assertTrue("$end ms: the curve ends at ${c.last().rpm} of ${s.last().rpm}", c.last().rpm > s.last().rpm - 200)
        }
    }

    /** No cell missing for more than 250 rpm, none more than [most] too high (the rpm's shiver leaves 3-5 %), but for two pulls of twenty. */
    private fun tells(step: Double, every: Double, most: Double) {
        val said = ArrayList<String>()
        for (ratio in listOf(50.0, 37.2)) for (seed in 1..10) {
            val c = DynoCalc.curve(pull(ratio, seed, step, every), 1630f, 1f).filter { it.rpm in 3000..7350 }
            val gap = c.zipWithNext { a, b -> b.rpm - a.rpm }.max()
            val high = c.maxOf { it.hp / truth(it.rpm.toDouble()) - 1 }
            if (gap > 250 || high > most) said += "%.0f rpm per km/h, seed %d: a gap of %d rpm, up to %.1f %% too much".format(ratio, seed, gap, high * 100)
        }
        assertTrue(said.joinToString("\n"), said.size <= 2)
    }
}
