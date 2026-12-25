package kg.forester.sg

import kg.forester.sg.service.LampCare
import kg.forester.sg.service.LampLog
import kg.forester.sg.service.lampRom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The cars whose ABS and DCCD lamps light with the stream (MM4VK3FK, ROM 4D42594006, 2026-12-25). */
class Beta28StreamLampTest {
    @Test fun `the saved choice goes once and only on a listed ROM`() {
        assertTrue(LampCare.clearDue("4D42594006", done = false))
        assertTrue(LampCare.clearDue("4d42594006", done = false))
        // turned on again by hand after that: it stays
        assertFalse(LampCare.clearDue("4D42594006", done = true))
        assertFalse(LampCare.clearDue("2F04207006", done = false))
        assertFalse(LampCare.clearDue("", done = false))
        assertTrue(lampRom("4D42594006"))
    }

    @Test fun `the marks are asked for on a listed ROM and on a manual STI with the stream on`() {
        assertTrue(LampCare.marksShown("4D42594006", "EDM Impreza STi 2007 MT", fastPoll = false))
        assertTrue(LampCare.marksShown("3352594107", "USDM Impreza STI 2016 MT", fastPoll = true))
        assertFalse(LampCare.marksShown("3352594107", "USDM Impreza STI 2016 MT", fastPoll = false))
        assertFalse(LampCare.marksShown("1", "JDM Forester STi 2004 MT", fastPoll = true))
        assertFalse(LampCare.marksShown("1", "JDM Impreza STi 2009 AT", fastPoll = true))
        assertFalse(LampCare.marksShown("1", "JDM Legacy GT 2004 AT", fastPoll = true))
        assertFalse(LampCare.marksShown("1", null, fastPoll = true))
    }

    private var now = 1_000_000L
    private val log = LampLog { now }

    private fun run(s: Int, rpm: Int) { repeat(s) { now += 1000; log.sample(rpm) } }

    @Test fun `a mark tells the stream against the engine's start`() {
        log.sample(0)
        run(10, 0)
        run(1, 900)
        run(30, 900)
        log.streamOn()
        run(12, 900)
        assertEquals("lamps: ABS/DCCD LIT (the driver's mark), engine started 42 s ago, stream on for 12 s, " +
            "first in this engine run 30 s after its start", log.line(lit = true))
        // the transmission's turn: another start of the stream, the first one stays
        log.streamOff(); log.streamOn()
        run(5, 900)
        log.streamOff()
        run(3, 900)
        assertEquals("lamps: ABS/DCCD not lit (the driver's mark), engine started 50 s ago, stream off for 3 s, " +
            "first in this engine run 30 s after its start", log.line(lit = false))
    }

    @Test fun `a stream already on as the engine starts counts from the start`() {
        log.sample(0)
        log.streamOn()
        run(5, 0)
        run(1, 800)
        run(9, 800)
        assertTrue(log.line(true), log.line(true).endsWith("engine started 9 s ago, stream on for 15 s, first in this engine run 0 s after its start"))
    }

    @Test fun `an engine found running is told as such and a break in the samples forgets it`() {
        run(1, 900)
        run(20, 900)
        assertTrue(log.line(true), "engine running for 20 s at least (its start not seen), no stream in this run" in log.line(true))
        now += 60_000
        log.sample(900)
        assertTrue(log.line(true), "engine running for 0 s at least" in log.line(true))
        log.sample(0)
        assertTrue(log.line(true), "engine not running" in log.line(true))
    }
}
