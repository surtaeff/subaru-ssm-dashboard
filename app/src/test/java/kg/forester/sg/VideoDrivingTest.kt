package kg.forester.sg

import kg.forester.sg.data.GpsFix
import kg.forester.sg.video.VideoDriving
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoDrivingTest {
    private fun fix(kmh: Float, arrivedMs: Long, speedKnown: Boolean = true, network: Boolean = false) =
        GpsFix(speedKmh = kmh, altitudeM = 0.0, accuracyM = 5f, satellites = 8, timeMs = 0L,
            speedKnown = speedKnown, arrivedMs = arrivedMs, network = network)

    @Test fun aFreshFixIsLookedAtAgainWhenItGetsOld() {
        val f = fix(20f, arrivedMs = 10_000L)
        val t = 11_000L
        val wait = VideoDriving.freshForMs(f, t)!!
        assertEquals(VideoDriving.GPS_FRESH_MS - 1_000L + 1, wait)
        // still counts just before, no longer at the re-check: the last fix of a lost GPS lets the car stop
        assertTrue(VideoDriving.moving(true, VideoDriving.speed(null, f, t + wait - 1)))
        assertFalse(VideoDriving.moving(true, VideoDriving.speed(null, f, t + wait)))
    }

    @Test fun nothingToWaitForWhenTheFixDoesNotCount() {
        assertNull(VideoDriving.freshForMs(null, 1_000L))
        assertNull(VideoDriving.freshForMs(fix(20f, arrivedMs = 1_000L, network = true), 1_500L))
        assertNull(VideoDriving.freshForMs(fix(20f, arrivedMs = 1_000L, speedKnown = false), 1_500L))
        // already too old
        assertNull(VideoDriving.freshForMs(fix(20f, arrivedMs = 1_000L), 1_000L + VideoDriving.GPS_FRESH_MS + 1))
        // arrival unknown: it never gets old in speed(), so no re-check either
        assertNull(VideoDriving.freshForMs(fix(20f, arrivedMs = 0L), 1_000_000L))
    }
}
