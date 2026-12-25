package kg.forester.sg

import kg.forester.sg.data.GpsFix
import kg.forester.sg.service.LapLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import kotlin.math.abs

/** The laps' start/finish line: the pass is timed between the fixes, and printed no finer than it is known. */
class LapLineTest {
    private val lat = 42.87
    private val lon = 74.59
    private val t0 = 1_800_000_000_000L

    /** A fix [m] metres past the line to the north, [side] metres off it. */
    private fun fix(ms: Long, m: Double, side: Double = 5.0, arrived: Long = ms - t0 + 1_000_000L, network: Boolean = false) = GpsFix(
        speedKmh = 90f, altitudeM = 700.0, accuracyM = if (network) 60f else 4f, satellites = 10, timeMs = ms,
        lat = lat + m / 111_320.0, lon = lon + side / (111_320.0 * Math.cos(Math.toRadians(lat))), arrivedMs = arrived, network = network,
    )

    /** Drives past the line at 25 m/s with a fix each [stepMs], the nearest one [offMs] from it; returns when it was passed. */
    private fun pass(l: LapLine, at: Long, stepMs: Long, offMs: Long): Long? {
        var got: Long? = null
        for (i in -10_000 / stepMs..10_000 / stepMs) {
            val ms = at + offMs + i * stepMs
            l.feed(fix(ms, (ms - at) / 1000.0 * 25.0), lat, lon)?.let { got = it }
        }
        return got
    }

    @Test fun aPassIsTimedBetweenTheFixes() {
        for ((step, off) in listOf(1000L to 0L, 1000L to 400L, 1000L to -450L, 450L to 200L, 100L to 30L)) {
            val got = pass(LapLine(), t0 + 50_000, step, off)
            assertTrue("$step $off: $got", got != null && abs(got - (t0 + 50_000)) <= 5)
        }
    }

    /** 200 km/h at a fix a second: 55 m from one to the next, none of them within the 25 m. */
    @Test fun aFastPassBetweenTwoFarFixesCounts() {
        val l = LapLine()
        var got: Long? = null
        for (i in -5..5) l.feed(fix(t0 + i * 1000L + 500L, (i + 0.5) * 55.6), lat, lon)?.let { got = it }
        assertEquals(t0.toDouble(), got!!.toDouble(), 5.0)
    }

    @Test fun drivingByFarFromTheLineIsNoPass() {
        val l = LapLine()
        for (i in -8..8) assertNull(l.feed(fix(t0 + i * 1000L, i * 25.0, side = 40.0), lat, lon))
    }

    /** Set where the car stands: it has to leave first. */
    @Test fun leavingTheLineIsNoPass() {
        val l = LapLine()
        for (i in 0..8) assertNull(l.feed(fix(t0 + i * 1000L, i * 20.0), lat, lon))
        assertEquals((t0 + 60_000).toDouble(), pass(l, t0 + 60_000, 1000, 300)!!.toDouble(), 5.0)
    }

    @Test fun theSameFixTwiceAndTheNetworksPlaceChangeNothing() {
        val l = LapLine()
        var got: Long? = null
        for (i in -10..10) {
            val ms = t0 + 300 + i * 1000L
            repeat(3) { l.feed(fix(ms, (ms - t0) / 1000.0 * 25.0), lat, lon)?.let { got = it } }
            // the network says "at the line" all the way
            assertNull(l.feed(fix(ms + 400, 0.0, network = true), lat, lon))
        }
        assertEquals(t0.toDouble(), got!!.toDouble(), 5.0)
    }

    @Test fun aClockSetOnTheWayIsSaid() {
        val l = LapLine()
        l.feed(fix(t0, 200.0), lat, lon)
        l.feed(fix(t0 + 1000, 225.0), lat, lon)
        assertFalse(l.clockSet)
        // an hour back, a second later
        assertNull(l.feed(fix(t0 + 2000 - 3_600_000, 250.0, arrived = 1_002_000L), lat, lon))
        assertTrue(l.clockSet)
        l.feed(fix(t0 + 3000 - 3_600_000, 275.0, arrived = 1_003_000L), lat, lon)
        assertFalse(l.clockSet)
    }

    @Test fun hundredthsOnlyFromAQuickReceiver() {
        assertFalse(LapLine().also { pass(it, t0, 1000, 0) }.fine)
        assertFalse(LapLine().also { pass(it, t0, 450, 0) }.fine)
        assertTrue(LapLine().also { pass(it, t0, 200, 0) }.fine)
        assertTrue(LapLine().also { pass(it, t0, 100, 0) }.fine)
    }

    @Test fun theTimeIsRoundedBeforeItIsSplit() {
        val was = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("1:23.45", LapLine.text(83.449f, true))
            assertEquals("1:23.4", LapLine.text(83.449f, false))
            assertEquals("0:05.0", LapLine.text(5f, false))
            // it was «0:60.00»
            assertEquals("1:00.00", LapLine.text(59.996f, true))
            assertEquals("1:00.0", LapLine.text(59.96f, false))
        } finally { Locale.setDefault(was) }
    }
}
