package kg.forester.sg

import kg.forester.sg.data.LogBlocks
import kg.forester.sg.data.LogReader
import kg.forester.sg.data.LogRole
import kg.forester.sg.data.logHoles
import kg.forester.sg.service.Housekeeping
import kg.forester.sg.service.LogClock
import kg.forester.sg.service.LogColumns
import kg.forester.sg.service.Pauses
import kg.forester.sg.service.PullFinder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The CSV logs (beta28): their time when the unit's clock is set on the way, reading them, the curves of the viewer. */
class Beta28UiLogTest {

    private val wall = 1_767_301_200_345L // 01-01, as the unit boots
    private val mono = 65_000L

    @Test fun theTimeGoesOnWhenTheClockIsSetForward() {
        val c = LogClock(wall, mono)
        assertEquals(wall - 345, c.t0)
        assertEquals(345L, c.time(wall, wall, mono))
        assertEquals(1345L, c.time(wall + 1000, wall + 1000, mono + 1000))
        // the date comes: 300 days on
        val day = 300L * 24 * 3600_000
        assertEquals(2345L, c.time(wall + day + 2000, wall + day + 2000, mono + 2000))
        assertEquals(3345L, c.time(wall + day + 3000, wall + day + 3000, mono + 3000))
        assertTrue("and the file is begun anew", c.moved(wall + day + 3000, mono + 3000))
    }

    @Test fun andWhenItIsSetBack() {
        val c = LogClock(wall, mono)
        val times = (0L..10L).map { i ->
            val w = wall + i * 1000 - if (i >= 5) 3000 else 0
            c.time(w, w, mono + i * 1000)
        }
        assertEquals((0L..10L).map { 345 + it * 1000 }, times)
        // three seconds are no reason for a new file
        assertFalse(c.moved(wall + 7000, mono + 10_000))
    }

    @Test fun anOrdinaryDriveKeepsTheSamplesOwnTimes() {
        val c = LogClock(wall, mono)
        // written a few ms after the sample's stamp, never the same few
        for (i in 1L..100L) assertEquals(345 + i * 100, c.time(wall + i * 100, wall + i * 100 + i % 7, mono + i * 100 + i % 7))
        assertFalse(c.moved(wall + 10_000, mono + 10_000))
    }

    @Test fun theClocksOwnDriftIsNoStep() {
        val c = LogClock(wall, mono)
        // 50 ms an hour apart, ten hours
        var last = 0L
        for (i in 1L..36_000L) {
            val w = wall + i * 1000 + i / 720
            val t = c.time(w, w, mono + i * 1000)
            assertTrue("$i: ${t - last}", i == 1L || t - last in 1000L..1001L)
            last = t
        }
    }

    @Test fun theLastColumnStaysTheWallClock() {
        assertEquals("7,1,2,$wall", LogColumns.line(wall, wall - 345, "1,2", time = 7))
        assertEquals("345,$wall", LogColumns.line(wall, wall - 345, ""))
    }

    // ---- reading a log ----

    private fun read(text: String) = LogReader.read({ java.io.BufferedReader(java.io.StringReader(text)) }, text.length.toLong())

    @Test fun ourOwnLogReadsAsItWas() {
        val t = read("\uFEFFTime,rpm,boost_bar,lockup_state,iam,epoch_ms\n0,800,-0.52,open,,1767301200000\n\n250, 1200 ,0.1,lock,,1767301200250\n500,,+1.5,,,1767301200500\n620,9")!!
        assertTrue(t.own)
        assertEquals(listOf("Time", "rpm", "boost_bar", "lockup_state", "iam", "epoch_ms"), t.head)
        // the last line, cut by a power loss, has a cell and a half: it counts with what it has
        assertArrayEquals(longArrayOf(0, 250, 500, 620), t.ms)
        assertArrayEquals(floatArrayOf(800f, 1200f, Float.NaN, 9f), t.column(1), 0f)
        assertArrayEquals(floatArrayOf(-0.52f, 0.1f, 1.5f, Float.NaN), t.column(2), 0f)
        // words only, nothing at all, no such column
        assertNull(t.column(3)); assertNull(t.column(4)); assertNull(t.column(-1)); assertNull(t.column(9))
    }

    @Test fun plainNumbersAreWhatTheyWere() {
        val r = java.util.Random(7)
        val texts = listOf("0", "-0.5", "14.70", "123456.789", "0.000001", "9999999", "3.", "-12", "0.3333", "101.325") +
            List(2000) { "%.${r.nextInt(5)}f".format(java.util.Locale.US, (r.nextDouble() - 0.5) * Math.pow(10.0, r.nextInt(6).toDouble())) }
        for (x in texts) assertEquals(x, x.toFloat(), LogReader.plain(x, 0, x.length), Math.ulp(x.toFloat()))
        for (x in listOf("", "-", ".", "1e7", "lock", "12,5", "1 200", "0x1F", "1.2.3")) assertTrue(x, LogReader.plain(x, 0, x.length).isNaN())
        // the exponent a ticked parameter over ten million is written with
        assertEquals(1.25e8f, read("Time,x\n0,1.25e+08")!!.column(1)!![0], 0f)
    }

    @Test fun theBatteryJournalKeepsItsTypes() {
        val t = read("time,type,volts,extra\n2026-12-20 08:00:00,resting,12.61,\n2026-12-20 08:01:00,crank,10.2,900\n")!!
        assertTrue(t.own)
        assertEquals(listOf("resting", "crank"), t.words!!.toList())
        assertArrayEquals(floatArrayOf(12.61f, 10.2f), t.column(2), 0f)
        assertEquals(60_000L, t.ms[1] - t.ms[0])
    }

    @Test fun anotherProgramsFile() {
        val t = read("Temp (C);Time;Boost [psi];Note\n80,5;00:00:01,5;1 200,25;a\n81;00:00:02,0;;\"b;c\"\n")!!
        assertFalse(t.own)
        assertEquals(1, t.timeCol)
        assertArrayEquals(longArrayOf(1500, 2000), t.ms)
        assertArrayEquals(floatArrayOf(80.5f, 81f), t.column(0), 0f)
        assertEquals(1200.25f, t.column(2)!![0], 0f)
        assertNull(t.column(3))
        // commas, and a first column that is no time of ours: read as another program's from the start
        val c = read("x,sec\n1,0.5\nabc,1\n2,1.5\n")!!
        assertFalse(c.own)
        assertEquals(3, c.rows)
        assertArrayEquals(longArrayOf(500, 1000, 1500), c.ms)
        // a clock past midnight goes on
        assertArrayEquals(longArrayOf(86_399_000, 86_401_000), read("time;a\n23:59:59;1\n00:00:01;2\n")!!.ms)
    }

    @Test fun aRomRaiderLogIsNotOneOfOurs() {
        // both ways it writes them: with commas its first column looked like our clock, and the units stayed in the names
        val a = read("Time (msec),Engine Speed (rpm),Throttle Opening Angle (%),Manifold Relative Pressure (bar)\n0,804,2.7,-0.7\n12,2900,100,0.4\n24,3100,100,0.9\n")!!
        assertFalse(a.own)
        assertArrayEquals("steps under 20 ms are still ms", longArrayOf(0, 12, 24), a.ms)
        assertArrayEquals(floatArrayOf(-0.7f, 0.4f, 0.9f), a.column(3), 0f)
        val b = read("Time;Engine Speed (rpm);Mass Airflow (g/s)\n0;804;2,97\n102;810;3,1\n")!!
        assertFalse(b.own)
        assertArrayEquals(longArrayOf(0, 102), b.ms)
        val c = read("Time,Coolant Temperature,Engine Speed,Manifold Relative Pressure,AET Signal,\n0,84,777,-0.64,0,\n312,84,778,-0.64,0,\n")!!
        assertFalse("JDMScan: no units at all", c.own)
        assertArrayEquals(longArrayOf(0, 312), c.ms)
        assertFalse("a word of everybody's", read("Time,IAM,Coolant Temperature (°C),Engine Speed (rpm),Manifold Relative Pressure (Bar),\n0,14,91,731,-0.64,\n388,14,91,735,-0.64,\n")!!.own)
        assertFalse(read("Time,AFR,RPM\n0,14.7,800\n100,14.6,810\n")!!.own)
        // ours, by any one column: short names, full ones, an old clock, a ticked parameter only
        for (h in listOf("Time,rpm,boost_bar", "Time,something (new),epoch_ms", "Time,Engine Speed (rpm),t_ms", "Time,P12 Engine Speed (rpm)",
            "Time," + kg.forester.sg.service.LogColumns.fullName(kg.forester.sg.service.LogColumns.all.first { it.key == "rpm" })))
            assertTrue(h, read(h + "\n0,800,1\n100,900,2\n")!!.own)
    }

    @Test fun nothingToRead() {
        for (x in listOf("", "\n\n", "Time,rpm\n", "Time,rpm\n12\n")) assertNull("«$x»", read(x))
    }

    @Test fun aLongDriveGoesIntoItsArrays() {
        val n = 60_000
        val sb = StringBuilder("Time,rpm,never,late\n")
        for (i in 0 until n) sb.append(i * 83L).append(',').append(800 + i % 5000).append(",,").append(if (i > 50_000) "1.5" else "").append('\n')
        val t = read(sb.toString())!!
        assertEquals(n, t.rows)
        assertEquals(800f + 59_999 % 5000, t.column(1)!![n - 1], 0f)
        assertEquals("a column is as long as the file", n, t.column(3)!!.size)
        assertTrue(t.column(3)!![50_000].isNaN())
        assertEquals(1.5f, t.column(3)!![50_001], 0f)
        assertNull(t.column(2))
    }

    @Test fun aPieceIsCutByTheSameRows() {
        val text = "\uFEFFTime,a\n0,1\n\n10,2\nbroken\n20,3\n30,4\n"
        val w = java.io.StringWriter()
        assertEquals(2, LogReader.cut(java.io.BufferedReader(java.io.StringReader(text)), w, ',', 1, 3))
        assertEquals("\uFEFFTime,a\n10,2\n20,3\n", w.toString())
    }

    // ---- its holes and its curve ----

    private fun holes(vararg gaps: Double): List<Int> {
        val t = DoubleArray(gaps.size + 1)
        for (i in gaps.indices) t[i + 1] = t[i] + gaps[i]
        val rate = Pauses.of(t)!!
        val h = logHoles(t, rate.limitS)
        assertEquals("the line breaks where the info line counts a pause", rate.pauses, h.cardinality())
        return (0..gaps.size).filter { h[it] }
    }

    @Test fun theLineBreaksAtThePausesOfTheInfoLine() {
        val stream = DoubleArray(20) { 0.083 }
        assertEquals("most of a second is the transmission's turn", emptyList<Int>(), holes(*stream, 0.9, *stream))
        assertEquals("four seconds are a silence (5 s drew a line over it)", listOf(21), holes(*stream, 4.0, *stream))
        // an ELM327's own pace is no hole
        val slow = DoubleArray(20) { 2.5 }
        assertEquals(emptyList<Int>(), holes(*slow))
        assertEquals(listOf(21), holes(*slow, 12.0, *slow))
    }

    @Test fun aPullIsFoundInAFileAsTheAppWritesIt() {
        val sb = StringBuilder("Time,rpm,pedal_pct,throttle_pct,boost_kpa,afr,fbkc_deg,gear\n")
        for (i in 0 until 400) {
            val pull = i in 200 until 250
            val rpm = if (pull) 2500 + (i - 200) * 80 else 2000
            sb.append(i * 100L).append(',').append(rpm).append(',').append(if (pull) "99.6" else "12.0").append(",,").append(if (pull) "95.0" else "-40.0").append(",11.2,-1.4,3\n")
        }
        val tb = read(sb.toString())!!
        val t = DoubleArray(tb.rows) { (tb.ms[it] - tb.ms[0]) / 1000.0 }
        fun col(name: String) = tb.column(tb.head.indexOf(name))
        val f = PullFinder.find(t, col("rpm"), col("pedal_pct"), col("throttle_pct"), col("boost_kpa"), col("fbkc_deg"), col("wideband_afr") ?: col("afr"), col("gear"))!!
        val p = f.pulls.single()
        assertEquals(20.0, p.startS, 0.11); assertEquals(4.9, p.seconds, 0.2)
        assertEquals(95f, p.boostKpa!!, 0f); assertEquals(3, p.gear)
        val (a, b) = PullFinder.window(p, t)
        assertEquals(p.seconds + 4, b - a, 1e-6)
        // a log without revs or gas has no button
        assertNull(PullFinder.find(t, null, col("pedal_pct"), null))
    }

    @Test fun aPullIsToldTheSameInAnyUnit() {
        val n = 100
        val t = DoubleArray(n) { it / 10.0 }
        val rpm = FloatArray(n) { if (it in 30..70) 2500f + (it - 30) * 80 else 2000f }
        val gas = FloatArray(n) { if (it in 30..70) 100f else 12f }
        fun pull(boost: Float, unit: String, afr: Float, afrUnit: String, wide: Float? = null) = PullFinder.find(t, buildMap {
            put(LogRole.RPM, PullFinder.Column(rpm, "об/мин")); put(LogRole.PEDAL, PullFinder.Column(gas, "%"))
            put(LogRole.BOOST, PullFinder.Column(FloatArray(n) { boost }, unit)); put(LogRole.AFR, PullFinder.Column(FloatArray(n) { afr }, afrUnit))
            wide?.let { put(LogRole.WIDEBAND, PullFinder.Column(FloatArray(n) { wide }, "AFR Gasoline")) }
        })!!.pulls.single()
        for (p in listOf(pull(95f, "кПа", 11.76f, ""), pull(0.95f, "бар", 0.8f, "lambda"), pull(0.95f, "bar", 11.76f, "AFR"), pull(13.7786f, "psi", 0.8f, "λ"))) {
            assertEquals(95f, p.boostKpa!!, 0.01f); assertEquals(11.76f, p.afr!!, 0.01f)
        }
        assertEquals("the gauge, not the sensor that stops at 11,14", 10.7f, pull(0.95f, "bar", 11.14f, "AFR", wide = 10.7f).afr!!, 0f)
    }

    /** ecutunr's first gear by JDMScan, 2025-10-03: no pedal in the file, and the throttle on the floor stands at 87. */
    @Test fun aPullByTheThrottleAlone() {
        val rpm = floatArrayOf(2465f, 2421f, 2832f, 3450f, 4072f, 4845f, 5660f, 6286f, 6830f, 6532f, 5915f, 5140f)
        val gas = floatArrayOf(40.39f, 74.12f, 86.27f, 87.06f, 87.06f, 87.06f, 87.06f, 89.41f, 90.98f, 0f, 0f, 46.67f)
        val f = PullFinder.find(DoubleArray(12) { it * 0.336 }, mapOf(LogRole.RPM to PullFinder.Column(rpm, ""), LogRole.THROTTLE to PullFinder.Column(gas, "")))!!
        val p = f.pulls.single()
        assertEquals(2832f, p.rpmFrom, 0f); assertEquals(6830f, p.rpmTo, 0f); assertFalse(f.byPedal)
    }

    /** The viewer asks the app's one rule and goes in far enough for a pull; both by the source, as it is a screen. */
    @Test fun theViewerGoesByTheCommonRule() {
        val s = java.io.File("src/main/java/kg/forester/sg/ui/LogViewer.kt").readText()
        assertTrue(s.contains("logHoles(t, rate?.limitS"))
        assertTrue(s.contains("RateText.log("))
        assertFalse("an hour's log stopped at 14 s", s.contains("coerceAtMost(256f)") || s.contains("coerceIn(1f, 256f)"))
    }

    /** The line as it was worked out before the blocks: row by row. */
    private fun plainPieces(t: DoubleArray, v: FloatArray, h: java.util.BitSet, i0: Int, i1: Int, w0: Double, w1: Double, columns: Float): List<List<Float>> {
        val out = ArrayList<ArrayList<Float>>()
        var piece: ArrayList<Float>? = null
        for (i in i0 until i1) {
            if (v[i].isNaN()) { piece = null; continue }
            if (h[i]) piece = null
            val c = ((t[i] - w0) * (columns / (w1 - w0))).toInt().toFloat()
            val p = piece ?: ArrayList<Float>().also { piece = it; out += it }
            if (p.isEmpty() || p[p.size - 3] != c) { p += c; p += v[i]; p += v[i] }
            else { p[p.size - 2] = minOf(p[p.size - 2], v[i]); p[p.size - 1] = maxOf(p[p.size - 1], v[i]) }
        }
        return out
    }

    @Test fun theBlocksGiveTheSameCurveAndFigures() {
        for (seed in 1L..60L) {
            val r = java.util.Random(seed)
            val n = 1 + r.nextInt(3000)
            val t = DoubleArray(n)
            for (i in 1 until n) t[i] = t[i - 1] + if (r.nextInt(400) == 0) 2 + r.nextInt(9).toDouble() else 0.06 + r.nextDouble() * 0.1
            var x = 100f
            var gone = 0
            val v = FloatArray(n) {
                if (r.nextInt(500) == 0) gone = r.nextInt(300)
                x += r.nextInt(21) - 10
                if (gone-- > 0) Float.NaN else x
            }
            val h = logHoles(t, 1.0)
            val b = LogBlocks(v, h)
            repeat(6) {
                val i0 = r.nextInt(n); val i1 = i0 + 1 + r.nextInt(n - i0)
                val some = (i0 until i1).filter { !v[it].isNaN() }.map { v[it] }
                val st = b.stats(i0, i1)
                if (some.isEmpty()) { assertTrue(st[0].isNaN() && st[3] == 0f); assertNull(b.extreme(i0, i1, true)) }
                else {
                    assertEquals(some.min(), st[0], 0f); assertEquals(some.max(), st[2], 0f)
                    assertEquals(some.average(), st[1].toDouble(), 0.01); assertEquals(some.size, st[3].toInt())
                    assertEquals((i0 until i1).first { v[it] == some.max() }, b.extreme(i0, i1, true))
                    assertEquals((i0 until i1).first { v[it] == some.min() }, b.extreme(i0, i1, false))
                }
                val w0 = t[i0]; val w1 = maxOf(t[i1 - 1], w0 + 0.1)
                val columns = 20f + r.nextInt(500)
                assertEquals("seed $seed, $i0..$i1", plainPieces(t, v, h, i0, i1, w0, w1, columns), b.pieces(t, i0, i1, w0, w1, columns).map { it.toList() })
            }
        }
    }

    // ---- the journals ----

    @Test fun aJournalIsTrimmedInOneStep() {
        val dir = java.nio.file.Files.createTempDirectory("journal").toFile()
        try {
            val f = java.io.File(dir, "battery.csv")
            val rows = List(60) { "2026-12-20 08:%02d:00,resting,12.61,".format(it) + "x".repeat(60) }
            f.writeText((listOf("time,type,volts,extra") + rows).joinToString("\n") + "\n")
            Housekeeping.trimCsv(f, 50)
            assertEquals(listOf("time,type,volts,extra") + rows.takeLast(50), f.readLines())
            assertEquals("nothing is left beside it", listOf("battery.csv"), dir.list()!!.toList())
            // the header is not one of the lines kept: it was trimmed again, to the same, every hour
            val at = f.lastModified()
            f.setLastModified(at - 100_000)
            Housekeeping.trimCsv(f, 50)
            assertEquals((at - 100_000) / 1000, f.lastModified() / 1000)
            // what can't be written leaves the journal as it was
            val whole = f.readText()
            java.io.File(dir, "battery.csv.tmp").mkdir()
            assertTrue(runCatching { Housekeeping.trimCsv(f, 10) }.isFailure)
            assertEquals(whole, f.readText())
        } finally { dir.deleteRecursively() }
    }
}
