package kg.forester.sg

import kg.forester.sg.service.StreamPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 746T4Z4J, ROM 4B04785207, KKL (log of 2026-12-29, 18:12-18:36, beta36): the regular list and the watched ones are 68
 * addresses, a request carries 64. The four without room made the stream stop for them, nobody read them, so they were
 * due again after the next frame: 75 values a minute (one in 808 ms) instead of one in 148 ms, for the whole drive.
 */
class Beta37NoRoomTest {
    /** Five minutes of the poll loop's own questions: a frame every 148 ms, a stop and a start 660 ms. */
    private fun stops(inStream: Boolean, leftOut: Boolean, fragile: Boolean = false, codesStop: Boolean = false): Int {
        var now = 0L; var readMs = 0L; var stops = 0; var isNew = true
        fun start() {
            if (StreamPlan.apartAtStart(inStream && !isNew, leftOut, now - readMs, isNew, codesStop && !isNew)) readMs = now
            isNew = false
        }
        start()
        while (now < 300_000L) {
            now += 148
            if (StreamPlan.watchApartDue(!inStream || leftOut, now - readMs, fragile)) { stops++; now += 660; start() }
        }
        return stops
    }

    @Test fun `the ones without room are read in the stop made for them`() {
        val n = stops(inStream = true, leftOut = true)
        assertTrue("$n stops in five minutes", n in 5..10)
    }

    @Test fun `as often as those the ECU does not stream`() {
        assertEquals(stops(inStream = false, leftOut = true), stops(inStream = true, leftOut = true))
    }

    @Test fun `seldom on a fragile ECU`() {
        assertTrue(stops(inStream = true, leftOut = true, fragile = true) in 1..5)
    }

    @Test fun `all of them in the stream, nothing is read apart`() {
        assertEquals(0, stops(inStream = true, leftOut = false))
        assertFalse(StreamPlan.apartAtStart(inStream = true, leftOut = false, sinceMs = 60_000L, newList = false))
    }

    @Test fun `not at the stop of another a moment after, nor at one for the codes`() {
        assertFalse(StreamPlan.apartAtStart(inStream = true, leftOut = true, sinceMs = 4_000L, newList = false))
        assertFalse(StreamPlan.apartAtStart(inStream = true, leftOut = true, sinceMs = 60_000L, newList = false, codesStop = true))
        assertTrue(StreamPlan.apartAtStart(inStream = true, leftOut = true, sinceMs = 60_000L, newList = false))
    }
}
