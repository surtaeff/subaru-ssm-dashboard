package kg.forester.sg

import kg.forester.sg.service.DynoCalc
import kg.forester.sg.service.DynoRun
import kg.forester.sg.service.DynoSample
import kg.forester.sg.service.DynoStore
import kg.forester.sg.service.LogScrub
import kg.forester.sg.service.PerfCalc
import kg.forester.sg.ui.recountTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Beta43Test {
    private val ratio = 46.0
    private val mass = 1650.0

    /** Wheel horsepower the made-up car has at [rpm]: flat past 6000, falling at the end. */
    private fun truth(rpm: Double) = when {
        rpm < 3000 -> 90 + (rpm - 1900) * 0.075
        rpm < 6000 -> 172 + (rpm - 3000) * 0.038
        rpm < 6800 -> 286.0
        else -> 286 - (rpm - 6800) * 0.09
    }

    /** The rpm each ms of a pull from 1950 to 7350 in one gear. */
    private val drive: List<Double> by lazy {
        val out = ArrayList<Double>()
        var rpm = 1950.0
        while (rpm < 7350) {
            val v = rpm / ratio / 3.6
            val a = (truth(rpm) * 735.5 / v - 0.5 * DynoCalc.RHO * 0.85 * v * v - 0.015 * mass * 9.81) / (mass * PerfCalc.rotatingMass(rpm.toInt(), v))
            rpm += a * 3.6 * ratio * 0.001
            out += rpm
        }
        out
    }

    /** The pull as the app reads it: [hz] short frames, a full read every 2 s from the sixth on, the first frames after it [late] ms old. */
    private fun pull(hz: Int, late: List<Int>): List<DynoSample> {
        fun at(ms: Int) = drive[ms.coerceIn(0, drive.size - 1)]
        val out = ArrayList<DynoSample>()
        fun add(ms: Int, old: Int) { val r = at(ms - old); out += DynoSample(1000L + ms, r.toInt(), (r / ratio).toInt().toFloat(), 100f, 100f) }
        var t = 0
        var full = 6000
        var since = 99
        while (t < drive.size) {
            if (t >= full) { full += 2000; t += 450; if (t < drive.size) add(t, 250); t += 300; since = 0; continue }
            add(t, late.getOrElse(since) { 0 })
            since++
            t += 1000 / hz
        }
        return out
    }

    /** Legacy spec.B, 2026-12-29: 375 hp at the wheels at 6850 rpm between cells of about 290, the pull before it the same. */
    @Test fun theFirstFramesAfterAFullReadMakeNoPeak() {
        for (hz in listOf(17, 28)) for (late in listOf(emptyList(), listOf(70, 50, 30), listOf(120, 90, 60, 30), listOf(200, 170, 140, 110, 80, 50, 20))) {
            val curve = DynoCalc.curve(pull(hz, late), mass.toFloat(), 1f)
            for (c in curve.filter { it.rpm > 3000 }) assertEquals("$hz Hz, late $late: hp at ${c.rpm}", truth(c.rpm.toDouble()), c.hp.toDouble(), truth(c.rpm.toDouble()) * 0.05)
            assertTrue("$hz Hz: ${curve.size} cells", curve.size >= 36)
        }
    }

    /** 888's question of 2026-12-30: a pull counted again with another mass must show other figures. */
    @Test fun anotherMassMovesThePower() {
        val s = pull(17, emptyList())
        val run = DynoRun(1000L, 1650f, 1f, 3, 46f, null, 29, 91f, 80, 1f, DynoCalc.ALGO)
        assertEquals(null, recountTo(run, "1650"))
        assertEquals(null, recountTo(run, "16"))
        assertEquals(1500f, recountTo(run, "1500"))
        val again = DynoStore.recounted(listOf(run), setOf(1000L), 1500f).single()
        assertEquals(1500f, again.countKg)
        assertEquals("the pull's own mass stays", 1650f, again.massKg)
        assertEquals(null, recountTo(again, "1500"))
        assertEquals("and back to it", 1650f, recountTo(again, "1650"))
        fun peak(r: DynoRun) = DynoCalc.curve(s, r.countKg, r.speedK).maxOf { it.hp }
        // nearly all of the power goes into the acceleration, so it follows the mass
        assertEquals(1500f / 1650f, peak(again) / peak(run), 0.03f)
        assertTrue("the screen sees another run", again != run)
    }

    /** The report carries the last pulls' samples as they came: a spike can't be explained from the curve alone. */
    @Test fun theReportCarriesTheSamplesOfThePulls() {
        val s = pull(17, emptyList())
        val run = DynoRun(1000L, 1650f, 1f, 3, 46f, null, 29, 91f, 80, 1f, DynoCalc.ALGO)
        val text = DynoStore.report(listOf(run to s, run.copy(startMs = 2L) to s.take(5), run.copy(startMs = 3L) to s))
        assertTrue(text.startsWith("\n--- dyno: the last pulls"))
        assertEquals("two pulls, no more", 2, Regex("mass 1650 kg").findAll(text).count())
        assertTrue(text.contains("0:${s[0].rpm}/${s[0].kmh.toInt()}/100"))
        val last = s.last()
        assertTrue(text.contains("${last.tMs - s[0].tMs}:${last.rpm}/${last.kmh.toInt()}/100"))
        assertEquals("nothing in it looks private", text, LogScrub.scrub(text))
        assertTrue("${text.length} characters", text.length < 6000)
        assertEquals("", DynoStore.report(emptyList()))
    }
}
