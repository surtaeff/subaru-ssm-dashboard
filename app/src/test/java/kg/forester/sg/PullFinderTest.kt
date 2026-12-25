package kg.forester.sg

import kg.forester.sg.service.PullFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The rule on made-up drives: no real log of a full-throttle run was at hand when it was written. */
class PullFinderTest {
    private class Drive(val t: DoubleArray, val rpm: FloatArray, val gas: FloatArray)

    /**
     * A minute: 2nd gear to 6300 with a manual shift into 3rd (10–20 s), a jab of a second (30 s), an automatic that
     * shifts up with the foot down (40–47 s); a row about every [step] s, none inside [hole].
     */
    private fun drive(step: Double, hole: ClosedFloatingPointRange<Double>? = null): Drive {
        val rnd = Random(1)
        val t = ArrayList<Double>(); val r = ArrayList<Float>(); val g = ArrayList<Float>()
        var x = 0.0
        while (x < 60) {
            val (rpm, gas) = when {
                x >= 10 && x < 14 -> 2500 + (x - 10) * 950 to 100f
                x >= 14 && x < 14.4 -> 5200 - (x - 14) * 2500 to 20f
                x >= 14.4 && x < 20 -> 4200 + (x - 14.4) * 380 to 100f
                x >= 30 && x < 31 -> 2000 + (x - 30) * 300 to 100f
                x >= 40 && x < 43 -> 3000 + (x - 40) * 900 to 100f
                x >= 43 && x < 47 -> 4000 + (x - 43) * 550 to 100f
                else -> 2000.0 to 20f
            }
            if (hole == null || x !in hole) { t += x; r += (rpm + rnd.nextDouble(-15.0, 15.0)).toFloat(); g += gas }
            x += step * rnd.nextDouble(0.95, 1.05)
        }
        return Drive(t.toDoubleArray(), r.toFloatArray(), g.toFloatArray())
    }

    private fun starts(f: PullFinder.Found) = f.pulls.map { it.startS }

    @Test
    fun theSamePullsAtEveryUsualRate() {
        for (step in listOf(0.05, 0.08, 0.14, 0.25, 0.54)) {
            val d = drive(step)
            val f = PullFinder.find(d.t, d.rpm, d.gas, null)!!
            assertEquals("at $step s: ${f.pulls}", 4, f.pulls.size)
            for ((at, want) in starts(f).zip(listOf(10.0, 14.4, 40.0, 43.0))) assertEquals("at $step s", want, at, step * 2 + 0.05)
            // each gear is its own pull, from its lowest to its highest revs
            assertEquals(6300f, f.pulls[0].rpmTo, 950 * step.toFloat() * 1.1f + 20)
            assertEquals(4000f, f.pulls[3].rpmFrom, 550 * step.toFloat() * 1.1f + 20)
        }
    }

    @Test
    fun aRowASecondIsTooRareForMost() {
        val d = drive(1.0)
        val f = PullFinder.find(d.t, d.rpm, d.gas, null)!!
        assertTrue("${f.pulls}", f.pulls.size < 4)
    }

    @Test
    fun aHoleEndsThePull() {
        val d = drive(0.08, 41.0..43.5)
        val f = PullFinder.find(d.t, d.rpm, d.gas, null)!!
        // the first gear of the automatic has a second of rows left, about 900 rpm: no pull; the next one starts after the hole
        assertEquals(3, f.pulls.size)
        assertEquals(43.5, f.pulls[2].startS, 0.2)
    }

    @Test
    fun theThrottleStandsInForThePedal() {
        val d = drive(0.1)
        val none = FloatArray(d.t.size) { Float.NaN }
        val f = PullFinder.find(d.t, d.rpm, none, d.gas)!!
        assertEquals(4, f.pulls.size)
        assertEquals(false, f.byPedal)
        // a cable throttle reads 91 with the pedal on the floor: enough for the throttle, not for a pedal
        val cable = FloatArray(d.t.size) { d.gas[it] * 0.91f }
        assertEquals(4, PullFinder.find(d.t, d.rpm, null, cable)!!.pulls.size)
        assertEquals(0, PullFinder.find(d.t, d.rpm, cable, null)!!.pulls.size)
    }

    @Test
    fun whatIsSaidWithNone() {
        val d = drive(0.1)
        fun said(k: Float, pedal: Boolean): String {
            val g = FloatArray(d.t.size) { d.gas[it] * k }
            return PullFinder.nothing(PullFinder.find(d.t, d.rpm, if (pedal) g else null, g)!!)
        }
        assertEquals("Дроссель в этом логе не поднимался выше 78 %, полный газ не определить", said(0.785f, false))
        assertEquals("Педаль в этом логе нажимали не больше 78 %: полного газа не было", said(0.785f, true))
        val flat = FloatArray(d.t.size) { 2500f }
        val f = PullFinder.find(d.t, flat, d.gas, null)!!
        assertEquals(0, f.pulls.size)
        assertEquals("Разгонов с полным газом не найдено", PullFinder.nothing(f))
    }

    @Test
    fun nothingToFindItBy() {
        val d = drive(0.1)
        val none = FloatArray(d.t.size) { Float.NaN }
        assertNull(PullFinder.find(d.t, null, d.gas, null))
        assertNull(PullFinder.find(d.t, none, d.gas, null))
        assertNull(PullFinder.find(d.t, d.rpm, null, null))
        assertNull(PullFinder.find(d.t, d.rpm, none, none))
        assertNull(PullFinder.find(DoubleArray(0), FloatArray(0), FloatArray(0), null))
    }

    @Test
    fun emptyCellsAreRowsNotMeasured() {
        val d = drive(0.08)
        val rpm = d.rpm.copyOf()
        for (i in rpm.indices) if (i % 7 == 3) rpm[i] = Float.NaN
        assertEquals(4, PullFinder.find(d.t, rpm, d.gas, null)!!.pulls.size)
        // two seconds of empty cells are a pause like any other
        val holed = d.rpm.copyOf()
        for (i in holed.indices) if (d.t[i] in 41.0..43.5) holed[i] = Float.NaN
        assertEquals(3, PullFinder.find(d.t, holed, d.gas, null)!!.pulls.size)
    }

    @Test
    fun peaksAndWords() {
        val d = drive(0.1)
        val n = d.t.size
        val boost = FloatArray(n) { if (d.t[it] in 12.0..13.0) 112f else if (d.gas[it] > 50) 60f else -60f }
        val fbkc = FloatArray(n) { if (d.t[it] in 12.0..12.5) -1.41f else 0f }
        val afr = FloatArray(n) { if (d.gas[it] > 50) 11.2f else 14.7f }
        val gear = FloatArray(n) { if (d.t[it] < 14.2) 2f else 3f }
        val f = PullFinder.find(d.t, d.rpm, d.gas, null, boost, fbkc, afr, gear)!!
        val p = f.pulls[0]
        assertEquals(112f, p.boostKpa!!, 0f)
        assertEquals(-1.41f, p.fbkc!!, 0f)
        assertEquals(2, p.gear)
        val said = PullFinder.text(p, 1, null)
        assertTrue(said, Regex("1 · 0:(09|10) · 2\\d{3}–6\\d{3} об/мин · [34],\\d с · передача 2 · наддув до 1,12 бар · AFR в конце 11,2 · FBKC −1,4°").matches(said))
        // no knock is worth saying too; a car without a turbo has no boost to tell, a column not logged is left out
        assertTrue(PullFinder.text(f.pulls[1], 2, null).endsWith("FBKC 0°"))
        val na = PullFinder.find(d.t, d.rpm, d.gas, null, FloatArray(n) { 1.5f })!!.pulls[0]
        assertNull(na.boostKpa)
        assertTrue(PullFinder.text(na, 1, null).endsWith(" с"))
        val (a, b) = PullFinder.window(p, d.t)
        assertEquals(p.startS - 2, a, 1e-6)
        assertEquals(p.startS + p.seconds + 2, b, 1e-6)
    }

    @Test
    fun theFloatAxisGivesTheSame() {
        val d = drive(0.1)
        val t = FloatArray(d.t.size) { d.t[it].toFloat() }
        assertEquals(4, PullFinder.find(t, d.rpm, d.gas, null)!!.pulls.size)
    }
}
