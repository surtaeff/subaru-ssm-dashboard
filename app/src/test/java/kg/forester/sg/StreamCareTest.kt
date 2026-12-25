package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.ModeScore
import kg.forester.sg.service.MuteMemory
import kg.forester.sg.service.RestartPause
import kg.forester.sg.service.StreamCare
import kg.forester.sg.service.StreamPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The A41009 (Legacy/Outback BP, ROM 2F04207406) logs of 2026-12: its stream ran 300 s at 12-13 samples a second until
 * the trouble-code look stopped it; the restart fell silent and plain requests gave 0.6-0.9 a second for the rest of
 * the drive. These are the rules that keep the stream going.
 */
class StreamCareTest {
    private val rom = "2F04207406"

    @Test fun fragileRoms() {
        assertTrue("known A41009", StreamCare.fragile(rom, 0, setting = true))
        assertTrue("lower case too", StreamCare.fragile(rom.lowercase(), 0, setting = true))
        assertFalse("an ordinary ROM", StreamCare.fragile("4244307006", 0, setting = true))
        assertTrue("an ordinary ROM after a silent restart this drive", StreamCare.fragile("4244307006", 1, setting = true))
        assertFalse("the switch off", StreamCare.fragile(rom, 3, setting = false))
    }

    @Test fun transmissionOnceAMinuteOnAFragileRom() {
        assertEquals(3000L, StreamCare.tcuGapMs(3000L, fragile = false))
        assertEquals(20_000L, StreamCare.tcuGapMs(20_000L, fragile = false))
        assertEquals(180_000L, StreamCare.tcuGapMs(3000L, fragile = true))
        assertEquals(240_000L, StreamCare.tcuGapMs(240_000L, fragile = true))
    }

    @Test fun codesNeverStopAFragileStream() {
        val w = CodeWatch()
        w.newConnection(1000L, fragile = true)
        // before the first stream: at once
        assertTrue(w.due(1000L, streaming = false, fragile = true))
        w.done(1000L)
        val later = 1000L + CodeWatch.EVERY_MS
        // B73CBUF9 at 299 s: the look would stop the stream; it waits for the stream to be down
        assertFalse(w.due(later, streaming = true, fragile = true))
        assertFalse(w.due(later + 60_000L, streaming = true, fragile = true))
        assertTrue("the transmission's turn stopped it anyway", w.due(later + 60_000L, streaming = false, fragile = true))
        // the driver's read on «Ошибки» asks at once, stream or not
        CodeWatch.ask()
        assertTrue(w.due(later + 1, streaming = true, fragile = true))
        w.done(later + 1)
    }

    @Test fun anOrdinaryRomKeepsTheFiveMinuteLook() {
        val w = CodeWatch()
        w.newConnection(0L)
        assertFalse(w.due(CodeWatch.FIRST_MS - 1, streaming = true))
        assertTrue(w.due(CodeWatch.FIRST_MS, streaming = true))
        w.done(CodeWatch.FIRST_MS)
        assertTrue(w.due(CodeWatch.FIRST_MS + CodeWatch.EVERY_MS, streaming = true, fragile = false))
    }

    @Test fun restartPauseLearntStepByStep() {
        var saved = ""
        val p = RestartPause(save = { saved = it })
        assertEquals(0L, p.pauseMs(rom))
        assertFalse("no pause, nothing to tell", p.framed(rom))
        assertEquals(300L, p.silent(rom))
        assertEquals(1000L, p.silent(rom))
        assertTrue("frames after the 1 s pause: told once", p.framed(rom))
        assertFalse(p.framed(rom))
        assertEquals(2000L, p.silent(rom))
        assertEquals("the top step stays", 2000L, p.silent(rom))
        assertEquals("not saved before the ECU is back (beta28)", "", saved)
        p.kept(rom)
        assertEquals("$rom=2000", saved)
        // the next drive starts from it
        val again = RestartPause(load = { saved })
        assertEquals(2000L, again.pauseMs(rom))
        assertEquals(0L, again.pauseMs("4244307006"))
    }

    /**
     * The key turned off while the stream restarted, on a unit with no ACC broadcast and a cable on the battery's pin 16:
     * on the wire a silent restart, and the ECU never comes back (StreamRestarts.forget takes the count back). Its pause
     * step goes too, or three such drives put 2 s before every stream restart of a healthy ECU for good.
     */
    @Test fun aKeyOffTakesItsStepBack() {
        var saved = "x"
        val p = RestartPause(save = { saved = it })
        assertEquals(300L, p.silent(rom))
        p.forget(rom)
        assertEquals(0L, p.pauseMs(rom))
        assertEquals("", saved)
        repeat(3) { p.silent(rom); p.forget(rom) }
        assertEquals("three drives ended by the key", 0L, p.pauseMs(rom))
        // a real one: the ECU came back, the step stays, a later forget has nothing to take
        assertEquals(300L, p.silent(rom))
        p.kept(rom)
        assertEquals("$rom=300", saved)
        p.forget(rom)
        assertEquals(300L, p.pauseMs(rom))
        assertEquals("$rom=300", saved)
        // the step after it, then the key: back to the one that worked
        assertEquals(1000L, p.silent(rom))
        p.forget(rom)
        assertEquals(300L, p.pauseMs(rom))
        // at the top there is no step to take back
        val top = RestartPause(load = { "$rom=2000" })
        assertEquals(2000L, top.silent(rom))
        top.forget(rom)
        assertEquals(2000L, top.pauseMs(rom))
    }

    /**
     * SVCDLGHS and NBRM9WKE (1.0-beta21, 2026-12-21): the 2 s pause was kept from an earlier drive, this drive had no
     * silent restart, so the transmission was still read every 3 s: 0.9 s of values, 2.5 s of nothing, all the time.
     */
    @Test fun aLearntPauseMakesTheInterruptionsRarer() {
        assertEquals(3000L, StreamCare.tcuGapMs(3000L, fragile = false, pauseMs = 0L))
        assertEquals(13_500L, StreamCare.tcuGapMs(3000L, fragile = false, pauseMs = 300L))
        assertEquals(90_000L, StreamCare.tcuGapMs(3000L, fragile = false, pauseMs = 2000L))
        assertEquals("a fragile one keeps its three minutes", 180_000L, StreamCare.tcuGapMs(3000L, fragile = true, pauseMs = 2000L))
        assertEquals("graphs on the screen", 300_000L, StreamCare.tcuGapMs(3000L, fragile = true, pauseMs = 2000L, graphs = true))
        assertEquals("an ordinary ROM: as ever", 3000L, StreamCare.tcuGapMs(3000L, fragile = false, pauseMs = 0L, graphs = true))
        assertEquals("a steady road, cool oil, nothing shown", 600_000L, StreamCare.tcuGapMs(3000L, fragile = true, pauseMs = 2000L, graphs = true, calm = true))
        assertEquals("only a fragile one waits for it", 3000L, StreamCare.tcuGapMs(3000L, fragile = false, calm = true))
    }

    @Test fun aPauseIsUnlearntWhenTheRestartsHold() {
        var saved = ""
        val other = "2F04505406"
        val p = RestartPause(load = { "$other=2000,$rom=2000" }, save = { saved = it })
        repeat(RestartPause.PROVEN - 1) { assertNull(p.relax(other)) }
        assertEquals(1000L, p.relax(other))
        repeat(RestartPause.PROVEN - 1) { assertNull(p.relax(other)) }
        assertEquals(300L, p.relax(other))
        // too short for it: back to the one that worked, and never tried below again
        assertEquals(1000L, p.silent(other))
        p.kept(other)
        repeat(RestartPause.PROVEN * 3) { assertNull(p.relax(other)) }
        assertEquals(1000L, p.pauseMs(other))
        // over drives too
        val again = RestartPause(load = { saved })
        assertEquals(1000L, again.pauseMs(other))
        repeat(RestartPause.PROVEN * 3) { assertNull(again.relax(other)) }
        // a known fragile ROM is not experimented on
        repeat(RestartPause.PROVEN * 3) { assertNull(p.relax(rom)) }
        assertEquals(2000L, p.pauseMs(rom))
    }

    @Test fun aKeyOffDuringTheTrialProvesNothing() {
        val other = "2F04505406"
        val p = RestartPause(load = { "$other=1000" })
        repeat(RestartPause.PROVEN) { p.relax(other) }
        assertEquals(300L, p.pauseMs(other))
        assertEquals(1000L, p.silent(other))
        p.forget(other)
        assertEquals(300L, p.pauseMs(other))
        repeat(RestartPause.PROVEN) { p.relax(other) }
        assertEquals("not held at the step the key made", 0L, p.pauseMs(other))
    }

    /** Z259PJUQ (2026-12-20 19:51): after a reconnect the first stream was silent, and 40 min of ~1 sample a second followed. */
    @Test fun aSilentFirstStreamIsTriedAgainOnAnEcuThatStreams() {
        assertTrue(StreamPlan.retryNoStream(prefer = true, sinceMs = StreamPlan.NO_STREAM_RETRY_MS))
        assertFalse("not at every mute", StreamPlan.retryNoStream(prefer = true, sinceMs = 5000L))
        assertFalse("an ECU not known to stream", StreamPlan.retryNoStream(prefer = null, sinceMs = 600_000L))
        assertFalse(StreamPlan.retryNoStream(prefer = false, sinceMs = 600_000L))
    }

    @Test fun restartPauseIgnoresJunk() {
        val p = RestartPause(load = { "=5,ABC=777,$rom=300,,X" })
        assertEquals(300L, p.pauseMs(rom))
        assertEquals(0L, p.pauseMs("ABC"))
    }

    /** [secs] seconds in [stream] mode at [perSec] samples a second, [muteSecs] of it with nothing (a mute and its recovery). */
    private fun ModeScore.run(rom: String, stream: Boolean, t0: Long, secs: Int, perSec: Int, muteSecs: Int = 0): Long {
        var t = t0
        for (s in 0 until secs) {
            val live = s < secs - muteSecs
            for (k in 0 until perSec) {
                at(rom, stream, t)
                if (live) sample()
                t += 1000L / perSec
            }
        }
        return t
    }

    @Test fun theStreamWinsWhenPlainRequestsKeepGoingMute() {
        val m = ModeScore()
        assertNull(m.preferStream(rom))
        // B73CBUF9 12-01: the stream at 12 a second for five minutes
        var t = m.run(rom, stream = true, t0 = 0L, secs = 300, perSec = 12)
        assertNull("plain requests not known yet", m.preferStream(rom))
        // then plain requests: answered 10 s, mute 3 s, again and again, ~1.5 a second while answering
        repeat(10) { t = m.run(rom, stream = false, t0 = t, secs = 13, perSec = 2, muteSecs = 3) }
        assertEquals(12.0, m.rate(rom, true)!!, 0.5)
        assertTrue(m.rate(rom, false)!! < 2.0)
        assertEquals(true, m.preferStream(rom))
        assertTrue(m.describe(rom).startsWith("stream 12"))
    }

    @Test fun plainRequestsWinWhenTheStreamGivesLess() {
        val m = ModeScore()
        // a stream that mostly falls silent: 2 s of frames, 8 s of silence and recovery
        var t = 0L
        repeat(10) { t = m.run(rom, stream = true, t0 = t, secs = 10, perSec = 12, muteSecs = 8) }
        repeat(5) { t = m.run(rom, stream = false, t0 = t, secs = 20, perSec = 8) }
        assertEquals(false, m.preferStream(rom))
    }

    @Test fun inBetweenLeavesItToTheOldRules() {
        val m = ModeScore()
        var t = m.run(rom, stream = true, t0 = 0L, secs = 40, perSec = 10)
        m.run(rom, stream = false, t0 = t, secs = 40, perSec = 8)
        assertNull("10 against 8 is no reason to switch", m.preferStream(rom))
    }

    @Test fun aLongGapCountsForNothing() {
        val m = ModeScore()
        m.at(rom, true, 0L)
        m.sample()
        // the car stood an hour: not an hour of stream with one sample
        m.at(rom, true, 3_600_000L)
        assertNull(m.rate(rom, true))
    }

    @Test fun scoresKeptOverDrives() {
        var saved = ""
        val m = ModeScore(save = { saved = it })
        val t = m.run(rom, stream = true, t0 = 0L, secs = 30, perSec = 12)
        m.run(rom, stream = false, t0 = t, secs = 30, perSec = 1)
        assertTrue(saved, saved.startsWith("$rom:"))
        val next = ModeScore(load = { saved })
        assertEquals(m.rate(rom, true)!!, next.rate(rom, true)!!, 0.01)
        assertEquals(true, next.preferStream(rom))
        assertNull(ModeScore(load = { "junk;;A:x:y" }).rate("A", true))
    }

    @Test fun muteMemoryIsADrive() {
        assertTrue(MuteMemory.recent(1000L, 1000L))
        assertTrue(MuteMemory.recent(1000L, 1000L + MuteMemory.DRIVE_MS))
        assertFalse(MuteMemory.recent(1000L, 1001L + MuteMemory.DRIVE_MS))
        assertFalse("a clock that went back", MuteMemory.recent(5000L, 1000L))
    }

    /** Z259PJUQ, 2026-12-25: four of eight transmission reads ended in 6–17 s of silence. */
    @Test fun theTransmissionWaitsOnlyWhereNothingCanHappenToIt() {
        assertTrue(StreamPlan.tcuCanWait(shown = false, atfC = 78, lamp = false, speedKmh = 70))
        assertFalse("on the screen", StreamPlan.tcuCanWait(shown = true, atfC = 78, lamp = false, speedKmh = 70))
        assertFalse("warm oil is watched", StreamPlan.tcuCanWait(shown = false, atfC = 85, lamp = false, speedKmh = 70))
        assertFalse("its lamp", StreamPlan.tcuCanWait(shown = false, atfC = 78, lamp = true, speedKmh = 70))
        assertFalse("snow, sand, a jam", StreamPlan.tcuCanWait(shown = false, atfC = 78, lamp = false, speedKmh = 12))
        assertFalse("not read yet", StreamPlan.tcuCanWait(shown = false, atfC = null, lamp = false, speedKmh = 70))
    }

    @Test fun theRestartPauseCountsFromTheEcusLastWord() {
        assertEquals("right after the transmission's answer: all of it", 1950L, StreamPlan.restLeft(2000L, 50L))
        assertEquals("a stream that stopped by itself 1.5 s ago", 500L, StreamPlan.restLeft(2000L, 1500L))
        assertEquals(0L, StreamPlan.restLeft(2000L, 5000L))
        assertEquals(0L, StreamPlan.restLeft(0L, 0L))
        assertEquals("never answered: 0 is not known", 2000L, StreamPlan.restLeft(2000L, 0L))
    }
}
