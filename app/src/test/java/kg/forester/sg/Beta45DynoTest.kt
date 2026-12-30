package kg.forester.sg

import kg.forester.sg.service.DynoCalc
import kg.forester.sg.service.DynoSample
import kg.forester.sg.service.GearSense
import kg.forester.sg.service.Gears
import kg.forester.sg.service.PerfCalc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The driver's «скачок на 4000 и на 6400» of 2026-12-30: neither was the engine's. */
class Beta45DynoTest {
    /** Wheel hp of a turbo engine: up to 225 by 4000, slowly to 262 at 6200, down to 245 at 7500. */
    private fun truth(rpm: Double): Double {
        val p = listOf(1500.0 to 50.0, 2800.0 to 160.0, 4000.0 to 225.0, 6200.0 to 262.0, 7600.0 to 243.0)
        val i = p.indexOfLast { it.first <= rpm }.coerceIn(0, p.size - 2)
        val (a, b) = p[i] to p[i + 1]
        return a.second + (b.second - a.second) * (rpm - a.first) / (b.first - a.first)
    }

    /** A pull in 3rd as the fast stream has it: 44 ms a frame, a hole for a full read every 2.7 s, the rpm [rough] off (24 on the real pull). */
    private fun pull(rough: Double, seed: Int): List<DynoSample> {
        val rnd = java.util.Random(seed.toLong()); val m = 1630.0; val ratio = 50.0
        val out = ArrayList<DynoSample>()
        var t = 0.0; var rpm = 1700.0; var next = 0.0; var hole = 5.6
        while (rpm < 7500) {
            val v = rpm / ratio / 3.6
            val a = (truth(rpm) * 735.5 / v - 0.5 * 1.2 * 0.85 * v * v - 0.015 * m * 9.81) / (m * PerfCalc.rotatingMass(rpm.toInt(), v))
            rpm += a * 3.6 * ratio * 0.002; t += 0.002
            if (t < next) continue
            if (t >= hole) {
                out += DynoSample((t * 1000).toLong() + 720, (rpm + a * 3.6 * ratio * 0.45).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + 0.885; hole = t + 2.7
            } else {
                out += DynoSample((t * 1000).toLong(), (rpm + rough * rnd.nextGaussian()).toInt(), (v * 3.6).toInt().toFloat(), 100f, 100f)
                next = t + 0.044
            }
        }
        return out
    }

    @Test fun noJumpInTheMiddleAndNoneAtAHole() {
        val top = (1600..7500 step 50).maxOf { truth(it.toDouble()) }
        val said = ArrayList<String>()
        for (seed in 1..20) {
            val c = DynoCalc.curve(pull(24.0, seed), 1630f, 1f).filter { it.rpm in 3000..7400 }
            val worst = c.maxOf { Math.abs(it.hp / truth(it.rpm.toDouble()) - 1) }
            val peak = c.maxOf { it.hp } / top
            // the rpm's shiver leaves some 5 % at the worst cell; with the window of beta44 it was 8 and the peak up to 9 % too high
            if (worst > 0.075 || peak > 1.035) said += "seed %d: off by %.1f %%, the peak %.3f".format(seed, worst * 100, peak)
        }
        assertTrue(said.joinToString("\n"), said.size <= 2)
    }

    @Test fun aGearLearnedTwiceIsOneGear() {
        val g = GearSense()
        fun drive(ratio: Float, n: Int) = repeat(n) { g.learn(ratio) }
        // 2nd came out as two: a crawl at 15 km/h, where a whole km/h is 7 %, made a cluster of its own beside it
        drive(104f, 200); drive(68f, 900); drive(73f, 40); drive(46.1f, 2000); drive(34.4f, 3000); drive(29.4f, 3000); drive(22.9f, 4000)
        assertEquals(6, g.gears().size)
        assertEquals(3, g.gearOf(46.1f))
        // a close box: 4th is 17 % over 5th and no slipping 5th
        assertEquals(4, g.gearOf(34.4f))
        assertEquals(5, g.gearOf(29.4f))
        assertEquals(3, Gears.estimate(4636, 101, automatic = false, learned = g.gears(), car = null))
        assertEquals(4, Gears.estimate(5266, 153, automatic = false, learned = g.gears(), car = null))
        // and a clutch slipping above 6th is still 6th's
        assertEquals(6, g.gearOf(25f))
    }

    @Test fun aLegacyIsNoForesterToTheAir() {
        for (m in listOf("BM", "BP", "BH", "GD", "GC", "VA")) assertEquals(m, 0.70, DynoCalc.cda(m), 0.0)
        for (m in listOf("SF", "SG", "SHNA", "SK", kg.forester.sg.ui.CAR3D_UNKNOWN, null)) assertEquals("$m", DynoCalc.CDA, DynoCalc.cda(m), 0.0)
        // every model there is has its place in one of the two
        val ids = kg.forester.sg.ui.CarModels3d.map { it.first }
        assertEquals(ids.filter { it.startsWith("S") || it == kg.forester.sg.ui.CAR3D_UNKNOWN }, ids.filter { DynoCalc.cda(it) == DynoCalc.CDA })
        val s = pull(0.0, 1)
        fun peak(cda: Double) = DynoCalc.curve(s, 1630f, 1f, null, 1.35, cda).maxOf { it.hp }
        assertEquals(7f, peak(DynoCalc.CDA) - peak(DynoCalc.cda("BM")), 2.5f)
        // 1 % of a grade at 130 km/h, 1630 kg
        assertEquals(7.8f, DynoCalc.gradeHp(1630f, 6500, 50f), 0.1f)
    }

    @Test fun theReportSaysTheGears() {
        assertEquals("\ngears learned, rpm per km/h: 104.0 68.0 46.1\n", kg.forester.sg.service.DynoStore.gearsLine(listOf(104f, 68f, 46.1f)))
        assertEquals("", kg.forester.sg.service.DynoStore.gearsLine(emptyList()))
    }
}
