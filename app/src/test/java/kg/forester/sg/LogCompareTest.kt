package kg.forester.sg

import kg.forester.sg.data.I18n
import kg.forester.sg.data.LogRole
import kg.forester.sg.data.tr
import kg.forester.sg.service.LogCompare
import kg.forester.sg.service.PullFinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LogCompareTest {
    /** A drive with a pull from [start] s: [perS] rpm a second from [low], a row each [step] s, revs [k] apart from the row's clock. */
    private class Drive(start: Double, low: Float, perS: Float, step: Double, seconds: Double = 5.0) {
        val t = DoubleArray(400) { it * step }
        val rpm = FloatArray(400) { i -> val x = t[i] - start; if (x < 0) low else if (x <= seconds) low + (x * perS).toFloat() else 1500f }
        val pedal = FloatArray(400) { i -> if (t[i] - start in 0.0..seconds) 100f else 10f }
        val pull = PullFinder.find(t, rpm, pedal, null)!!.pulls.single()
    }

    @Test fun `two pulls lie together where both have the same revs`() {
        // the second starts from fewer revs: laid start on start it would seem slower by what the first never drove
        val a = Drive(start = 10.0, low = 3000f, perS = 700f, step = 0.08)
        val b = Drive(start = 14.3, low = 2300f, perS = 700f, step = 0.1)
        val s = LogCompare.shift(a.t, a.rpm, a.pull, b.t, b.rpm, b.pull)
        for (rpm in listOf(3300f, 4000f, 5000f)) {
            val x = LogCompare.crossing(a.t, a.rpm, a.pull.from, a.pull.to, rpm)!!
            val y = LogCompare.crossing(b.t, b.rpm, b.pull.from, b.pull.to, rpm)!! + s
            assertEquals("at $rpm", x, y, 0.02)
        }
        assertEquals("a second from 2300 to 3000 before the first began", 10.0 - (14.3 + 1.0), s, 0.05)
    }

    @Test fun `pulls with no revs in common are laid start on start`() {
        val a = Drive(start = 5.0, low = 5500f, perS = 500f, step = 0.1, seconds = 3.0)
        val b = Drive(start = 9.0, low = 2000f, perS = 700f, step = 0.1, seconds = 3.0)
        assertEquals(a.pull.startS - b.pull.startS, LogCompare.shift(a.t, a.rpm, a.pull, b.t, b.rpm, b.pull), 1e-9)
        assertEquals("no revs to go by", a.pull.startS - b.pull.startS, LogCompare.shift(a.t, null, a.pull, b.t, b.rpm, b.pull), 1e-9)
    }

    @Test fun `by revs, the slower pull lies on the faster one at every rpm`() {
        val a = Drive(start = 10.0, low = 3000f, perS = 700f, step = 0.08)
        val b = Drive(start = 14.3, low = 2300f, perS = 450f, step = 0.1, seconds = 7.0)
        val t = LogCompare.byRpm(a.t, a.rpm, a.pull, b.t, b.rpm, b.pull)!!
        assertEquals(b.t.size, t.size)
        for (i in 1 until t.size) assertTrue("the time goes back at $i", t[i] >= t[i - 1])
        for (rpm in listOf(3300f, 4000f, 5000f)) assertEquals("at $rpm",
            LogCompare.crossing(a.t, a.rpm, a.pull.from, a.pull.to, rpm)!!, LogCompare.crossing(t, b.rpm, b.pull.from, b.pull.to, rpm)!!, 0.02)
        assertEquals("by its own clock before the pull", 0.1, t[1] - t[0], 1e-9)
        assertEquals("and after it", 0.1, t[399] - t[398], 1e-9)
        val none = Drive(start = 9.0, low = 5800f, perS = 500f, step = 0.1, seconds = 3.0)
        val low = Drive(start = 9.0, low = 2000f, perS = 700f, step = 0.1, seconds = 3.0)
        assertNull("no revs in common", LogCompare.byRpm(low.t, low.rpm, low.pull, none.t, none.rpm, none.pull))
    }

    @Test fun `by revs with empty cells and a dip the time never goes back`() {
        val a = Drive(start = 10.0, low = 2500f, perS = 700f, step = 0.08)
        val b = Drive(start = 14.0, low = 2500f, perS = 600f, step = 0.1)
        b.rpm[150] = Float.NaN; b.rpm[151] = Float.NaN; b.rpm[160] = b.rpm[158] - 40f
        val t = LogCompare.byRpm(a.t, a.rpm, a.pull, b.t, b.rpm, b.pull)!!
        assertTrue(t.none { it.isNaN() })
        for (i in 1 until t.size) assertTrue("at $i", t[i] >= t[i - 1])
    }

    @Test fun `the time of both over the revs they have in common`() {
        val a = Drive(start = 10.0, low = 3000f, perS = 700f, step = 0.08)
        val b = Drive(start = 14.3, low = 2330f, perS = 500f, step = 0.1, seconds = 7.0)
        val c = LogCompare.common(a.t, a.rpm, a.pull, b.t, b.rpm, b.pull)!!
        assertTrue("$c", c.from in 3000..3100 && c.to in 5600..5800)
        assertEquals((c.to - c.from) / 700.0, c.first, 0.03)
        assertEquals((c.to - c.from) / 500.0, c.second, 0.03)
        assertEquals("3100–5700 об/мин: 5,20 с, в первом 3,71 с", LogCompare.commonText(LogCompare.Common(3100, 5700, 3.714, 5.2)))
        val short = Drive(start = 9.0, low = 5000f, perS = 500f, step = 0.1, seconds = 3.0)
        assertNull("too few revs in common", LogCompare.common(a.t, a.rpm, a.pull, short.t, short.rpm, short.pull)?.takeIf { it.to - it.from < 1000 })
    }

    @Test fun `revs with empty cells between are read across them`() {
        val t = doubleArrayOf(0.0, 0.1, 0.2, 0.3, 0.4)
        val r = floatArrayOf(3000f, Float.NaN, 3200f, Float.NaN, 3400f)
        assertEquals(0.3, LogCompare.crossing(t, r, 0, 4, 3300f)!!, 1e-6)
        assertNull("never got there", LogCompare.crossing(t, r, 0, 4, 3500f))
        assertNull("was over it from the first row", LogCompare.crossing(t, r, 0, 4, 2900f))
    }

    @Test fun `the pull meant is the one under the cursor, else the nearest`() {
        fun p(start: Double, s: Double) = PullFinder.Pull(0, 1, start, s, 2500f, 6000f)
        val all = listOf(p(10.0, 5.0), p(60.0, 4.0), p(100.0, 6.0))
        assertEquals(60.0, LogCompare.pullAt(all, 62.0)!!.startS, 0.0)
        assertEquals(10.0, LogCompare.pullAt(all, 30.0)!!.startS, 0.0)
        assertEquals(100.0, LogCompare.pullAt(all, 5000.0)!!.startS, 0.0)
        assertNull(LogCompare.pullAt(emptyList(), 1.0))
    }

    @Test fun `both pulls are whole in the window`() {
        fun p(start: Double, s: Double) = PullFinder.Pull(0, 1, start, s, 2500f, 6000f)
        val t = DoubleArray(1000) { it * 0.1 }
        val (from, to) = LogCompare.window(p(20.0, 5.0), p(50.0, 8.0), -31.0, t)
        assertEquals("the second begins a second earlier", 17.0, from, 1e-9)
        assertEquals("and ends last", 29.0, to, 1e-9)
        val (a, b) = LogCompare.window(p(1.0, 5.0), p(1.0, 5.0), 0.0, t)
        assertTrue(a == 0.0 && b == 8.0)
    }

    @Test fun `the same parameter is found by its column, then by its name, then by what it is`() {
        fun n(key: String, title: String, unit: String, role: LogRole? = null) = LogCompare.Name(key, title, unit, role)
        val mine = n("c4 Boost (bar)", "Boost", "бар", LogRole.BOOST)
        assertEquals(LogCompare.Twin(1, 1f), LogCompare.twin(mine, listOf(n("c1 RPM", "RPM", ""), mine)))
        assertEquals("another place in the file", LogCompare.Twin(0, 1f), LogCompare.twin(mine, listOf(n("c9 boost (bar)", "boost", "бар"))))
        assertEquals("RomRaider's own two ways to write it", 0, LogCompare.twin(n("c3", "A/F Sensor #1", "AFR"), listOf(n("c1", "AF Sensor #1", "AFR")))!!.at)
        assertEquals("g/s and gs", 0, LogCompare.twin(n("c3", "Mass Airflow", "g/s"), listOf(n("c1", "Mass Airflow", "gs")))!!.at)
        val psi = LogCompare.twin(mine, listOf(n("c4 Boost (psi)", "Boost", "psi")))!!
        assertEquals("14,5 psi are a bar", 1f, 14.5038f * psi.times, 0.001f)
        val ours = LogCompare.twin(mine, listOf(n("rpm", "Обороты", "об/мин", LogRole.RPM), n("boost_kpa", "Наддув (отн.)", "кПа", LogRole.BOOST)))!!
        assertEquals(1, ours.at)
        assertEquals(0.95f, 95f * ours.times, 0.001f)
        assertEquals("our revs in RomRaider's log", 0, LogCompare.twin(n("rpm", "Обороты", "об/мин", LogRole.RPM), listOf(n("c7", "Engine Speed", "", LogRole.RPM)))!!.at)
        val lambda = LogCompare.twin(n("afr", "AFR", "", LogRole.AFR), listOf(n("c7", "Wideband", "lambda", LogRole.AFR)))!!
        assertEquals("λ 0,8 is an AFR of 11,8", 11.76f, 0.8f * lambda.times, 0.01f)
        val mph = LogCompare.twin(n("speed_kmh", "Скорость", "км/ч", LogRole.SPEED), listOf(n("c7", "Vehicle Speed", "mph", LogRole.SPEED)))!!
        assertEquals("60 mph", 96.56f, 60f * mph.times, 0.01f)
        assertNull("°F are not °C times something", LogCompare.twin(n("c1", "Coolant Temperature", "C"), listOf(n("c7", "Coolant Temperature", "F"))))
        val sensors = listOf(n("c1", "A/F Sensor #1", "AFR", LogRole.AFR), n("c9", "Innovate Wideband AFR", "AFR Gasoline", LogRole.WIDEBAND))
        assertEquals("a gauge with a gauge, not with the ECU's sensor", 1, LogCompare.twin(n("wideband_afr", "AFR ШДК USB", "", LogRole.WIDEBAND), sensors)!!.at)
        assertEquals(0, LogCompare.twin(n("afr", "AFR", "", LogRole.AFR), sensors)!!.at)
        assertNull(LogCompare.twin(mine, emptyList()))
        // JDMScan names no units: its numbers are taken for what ours are in
        val ours2 = listOf(n("speed_kmh", "Скорость", "миль/ч", LogRole.SPEED), n("maf_gs", "MAF", "г/с", LogRole.MAF), n("coolant_c", "Темп. ОЖ", "°C", LogRole.COOLANT))
        assertEquals("shown in miles, its km/h are taken over", 1.609f, LogCompare.twin(n("c6", "Vehicle Speed", "", LogRole.SPEED), ours2)!!.times, 0.001f)
        assertEquals(LogCompare.Twin(1, 1f), LogCompare.twin(n("c8", "Mass Air Flow", "", LogRole.MAF), ours2))
        assertEquals(LogCompare.Twin(2, 1f), LogCompare.twin(n("c1", "Coolant Temperature", "", LogRole.COOLANT), ours2))
        // the same program with its units and without
        val named = listOf(n("c2", "Engine Speed", "об/мин", LogRole.RPM), n("c3", "Fuel Injection #1 Pulse", "мс"), n("c4", "Tank Pressure", "кПа"))
        assertEquals(LogCompare.Twin(0, 1f), LogCompare.twin(n("c4", "Engine Speed", "", LogRole.RPM), named))
        assertEquals(LogCompare.Twin(1, 1f), LogCompare.twin(n("c13", "Fuel Injection #1 Pulse", ""), named))
        assertNull("of what?", LogCompare.twin(n("c13", "Tank Pressure", ""), named))
        assertNull("°F", LogCompare.twin(n("c1", "Coolant Temperature", "F", LogRole.COOLANT), ours2))
    }

    @Test fun `the shift in words`() {
        assertEquals("+0,35 с", LogCompare.shiftText(0.35))
        assertEquals("−12,40 с", LogCompare.shiftText(-12.4))
        assertEquals("0,00 с", LogCompare.shiftText(-0.001))
        assertEquals(0.05, LogCompare.step(8.0), 1e-9)
        assertEquals(3.0, LogCompare.step(600.0), 1e-9)
    }

    @Test fun `in English no Russian letter is left`() {
        val lines = File("src/main/assets/i18n/en.tsv").readLines()
        try {
            I18n.install(lines)
            I18n.english = true
            val times = LogCompare.commonText(LogCompare.Common(2600, 6400, 5.43, 6.79))
            for (s in listOf(times, times + " · " + tr("сдвиг ${LogCompare.shiftText(-0.35)}"), times + " · " + tr("по одинаковым оборотам"), "сдвиг ${LogCompare.shiftText(1.0)}",
                "Разгон 2 · 27.12.2026 20:59", "На графиках сейчас разгон 3, второй ляжет на него по одинаковым оборотам. Потом его можно подвинуть."))
                assertFalse("$s -> ${tr(s)}", tr(s).any { it in 'а'..'я' || it in 'А'..'Я' })
        } finally { I18n.english = false; I18n.install(emptyList()) }
    }
}
