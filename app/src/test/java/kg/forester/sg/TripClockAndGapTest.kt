package kg.forester.sg

import kg.forester.sg.data.GpsFix
import kg.forester.sg.data.Trip
import kg.forester.sg.service.FuelCalc
import kg.forester.sg.service.GpsPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a trip does when the unit's clock is set, the ECU goes silent and the app is stopped on the way. */
class TripClockAndGapTest {
    private val day = 86_400_000L
    private val t0 = 1_780_000_000_000L

    /** Log NTKFT86J: the unit started on 1 January and got the date (30 November) with the engine already running. */
    @Test fun theClockSetForwardIsSeen() {
        assertEquals(330 * day, FuelCalc.clockStepMs(t0, t0 + 330 * day + 75, 50_000, 50_075))
    }

    /** Enderold's trip of -11614 h: the clock came back a year old. */
    @Test fun theClockSetBackIsSeen() {
        assertEquals(-11_614L * 3_600_000, FuelCalc.clockStepMs(t0, t0 - 11_614L * 3_600_000 + 250, 50_000, 50_250))
    }

    @Test fun timePassingIsNotAStep() {
        assertNull("a minute of sleep, by both clocks", FuelCalc.clockStepMs(t0, t0 + 60_000, 50_000, 110_000))
        assertNull("the clock trimmed by 3 s", FuelCalc.clockStepMs(t0, t0 + 3_250, 50_000, 50_250))
        assertNull("the first look", FuelCalc.clockStepMs(0, t0, 0, 50_000))
    }

    // ---- the app stopped in the middle of a trip

    private val saved = Trip(id = 7, startMs = t0 - 20 * 60_000, endMs = t0, distanceKm = 12.0, fuelL = 1.4)
    private fun goesOn(sinceMs: Long = 40_000, then: String = "rom:2F12", now: String = "rom:2F12", refill: Long? = t0 - day) =
        FuelCalc.goesOn(saved, t0 + sinceMs, then, now, refill)

    @Test fun theTripGoesOnAfterARestart() {
        assertTrue(goesOn())
        assertTrue("no refills at all", goesOn(refill = null))
        assertTrue("up to the two minutes that end a trip anyway", goesOn(sinceMs = 120_000))
        assertFalse(goesOn(sinceMs = 121_000))
        assertFalse("the clock went back", goesOn(sinceMs = -5_000))
    }

    @Test fun anotherCarStartsItsOwnTrip() {
        assertFalse(goesOn(now = "rom:3E12"))
        assertFalse("a car nobody recognised is not the same one", goesOn(then = "", now = ""))
        assertFalse(goesOn(now = ""))
    }

    @Test fun aRefillEndsTheTrip() {
        assertFalse(goesOn(refill = t0 + 20_000))
        assertFalse(goesOn(refill = t0))
    }

    // ---- the ECU silent for 40 to 120 s

    /** Fixes once a second going north at [kmh]; the longitude stays. */
    private fun drive(fromMs: Long, toMs: Long, kmh: (Long) -> Float): List<GpsPath.Fix> {
        var lat = 43.0
        return (fromMs..toMs step 1000).map { t ->
            lat += kmh(t) / 3600.0 / 111.32
            GpsPath.Fix(t, kmh(t), lat, 74.0)
        }
    }

    @Test fun theRoadOfALongSilenceByGps() {
        // 78 s at 60 km/h: 1.3 km the trip used to lose
        assertEquals(1.3, GpsPath.km(drive(0, 200_000) { 60f }, 60_000, 138_000)!!, 0.01)
        // the fixes don't fall on the silence's ends
        assertEquals(1.3, GpsPath.km(drive(700, 200_700) { 60f }, 60_000, 138_000)!!, 0.01)
        // half of it at the lights
        assertEquals(0.65, GpsPath.km(drive(0, 200_000) { if (it < 99_000) 60f else 0f }, 60_000, 138_000)!!, 0.02)
        // standing all along (log 81a253: 68 s of silence at a stop)
        assertEquals(0.0, GpsPath.km(drive(0, 200_000) { 0f }, 60_000, 128_000)!!, 1e-9)
    }

    @Test fun aRoadGpsDidNotSeeIsNotMadeUp() {
        val whole = drive(0, 200_000) { 60f }
        assertNull("nothing at all", GpsPath.km(emptyList(), 60_000, 138_000))
        assertNull("no fix before the silence's start", GpsPath.km(whole.filter { it.ms > 70_000 }, 60_000, 138_000))
        assertNull("none at its end", GpsPath.km(whole.filter { it.ms < 130_000 }, 60_000, 138_000))
        assertNull("a tunnel", GpsPath.km(whole.filter { it.ms !in 80_000..100_000 }, 60_000, 138_000))
        // the place jumped 3 km on with no speed to match
        val thrown = whole.map { if (it.ms < 100_000) it else GpsPath.Fix(it.ms, it.kmh, it.lat + 0.03, it.lon) }
        assertNull(GpsPath.km(thrown, 60_000, 138_000))
        assertNull("an impossible speed", GpsPath.km(whole.map { if (it.ms == 90_000L) GpsPath.Fix(it.ms, 420f, it.lat, it.lon) else it }, 60_000, 138_000))
    }

    @Test fun onlyGoodFixesAreKept() {
        fun fix(at: Long, acc: Float = 5f, net: Boolean = false, speed: Boolean = true) = GpsFix(
            speedKmh = 72f, altitudeM = 0.0, accuracyM = acc, satellites = 8, timeMs = 0, lat = 43.0 + at / 1000 * 0.02 / 111.32, lon = 74.0,
            speedKnown = speed, arrivedMs = at, network = net,
        )
        val from = 10_000_000L // later than anything another test may have left there
        for (i in 0..60) GpsPath.add(fix(from + i * 1000L))
        assertEquals(1.0, GpsPath.km(from + 5_000, from + 55_000)!!, 0.01)
        // from here on only poor ones, the network's and ones without a speed: the end of the silence has no good fix
        for (i in 61..90) GpsPath.add(fix(from + i * 1000L, acc = if (i % 3 == 0) 40f else 5f, net = i % 3 == 1, speed = i % 3 != 2))
        assertNull(GpsPath.km(from + 5_000, from + 85_000))
    }
}
