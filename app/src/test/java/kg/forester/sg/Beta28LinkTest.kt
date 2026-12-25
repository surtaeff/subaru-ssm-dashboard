package kg.forester.sg

import kg.forester.sg.service.LogUpload
import kg.forester.sg.service.SilentStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Beta28LinkTest {
    private var now = 1_000_000L

    /** 8N9TN2Y8: silent from the start with the echo on the line, rounds of about 20 s. */
    @Test fun `a known car silent from the start gets its line and cable reset`() {
        val s = SilentStart { now }
        assertEquals(SilentStart.Step.LINE_LOW, s.next(known = true, echo = true))
        now += 5_000
        assertEquals(SilentStart.Step.REOPEN, s.next(known = true, echo = true))
        // the ignition off looks the same: the next pair only after a minute, then two
        now += 20_000
        assertNull(s.next(known = true, echo = true))
        now += 41_000
        assertEquals(SilentStart.Step.LINE_LOW, s.next(known = true, echo = true))
        assertEquals(SilentStart.Step.REOPEN, s.next(known = true, echo = true))
        now += 61_000
        assertNull(s.next(known = true, echo = true))
        now += 60_000
        assertEquals(SilentStart.Step.LINE_LOW, s.next(known = true, echo = true))
    }

    @Test fun `the resets grow rarer up to eight minutes and start afresh once the ECU answers`() {
        assertEquals(listOf(60_000L, 120_000L, 240_000L, 480_000L, 480_000L), (1..5).map { SilentStart.waitMs(it) })
        val s = SilentStart { now }
        s.next(true, true); s.next(true, true)
        s.reset()
        assertEquals(SilentStart.Step.LINE_LOW, s.next(known = true, echo = true))
    }

    @Test fun `an unknown car or a cable without echo is left alone`() {
        val s = SilentStart { now }
        assertNull(s.next(known = false, echo = true))
        assertNull(s.next(known = true, echo = false))
        // and neither used up a step
        assertEquals(SilentStart.Step.LINE_LOW, s.next(known = true, echo = true))
    }

    @Test fun `the kept log goes a minute after the failure, then more seldom`() {
        val r = LogUpload.KeptRetry()
        assertFalse(r.due(kept = true, now = 1_000))
        assertFalse(r.due(kept = true, now = 31_000))
        assertTrue(r.due(kept = true, now = 61_000))
        assertFalse(r.due(kept = true, now = 121_000))
        assertTrue(r.due(kept = true, now = 181_000))
        assertEquals(60 * 60_000L, LogUpload.KeptRetry.waitMs(99))
    }

    @Test fun `a network that comes up sends it at once, but not over and over`() {
        val r = LogUpload.KeptRetry()
        r.due(true, 1_000)
        repeat(3) { t -> r.due(true, 61_000L + t * 1_000_000L) }
        val t = 2_061_000L
        r.networkUp()
        assertFalse(r.due(true, t + 30_000))
        assertTrue(r.due(true, t + 60_000))
        assertFalse(r.due(true, t + 90_000))
        // nothing kept: all forgotten
        assertFalse(r.due(kept = false, now = t + 120_000))
        assertFalse(r.due(kept = true, now = t + 150_000))
    }
}
