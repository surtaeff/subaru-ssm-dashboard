package kg.forester.sg

import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.ModeScore
import kg.forester.sg.service.RestartPause
import kg.forester.sg.service.StreamCare
import kg.forester.sg.service.StreamPlan
import kg.forester.sg.service.StreamRestarts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The A41009 drives of the logs (2026-12) replayed through the stream's decisions (StreamPlan, CodeWatch, StreamCare,
 * StreamRestarts, ModeScore, RestartPause), called in the order EcuService's poll loop calls them. With StreamCare off
 * the replay must predict 1.0-beta19's own interruptions at the times the logs show them (that checks the replay);
 * with it on, the same drives must run their stream through. Times are ms after the ECU init of the connection, read
 * off the logs by scratchpad/logs3/replay_fixture.py: «TX stream», «stream stopped», the TX of the code read
 * (A8 … 8E) and of the transmission (80 18 F0), and the «ecu sample gaps: N in S s» windows.
 */
class StreamReplayTest {
    /** EcuService's poll loop as far as the stream's decisions go, on the drive's clock. */
    private class Loop(val rom: String, val manual: Boolean, val care: Boolean, val restarts: StreamRestarts, val score: ModeScore) {
        val codes = CodeWatch()
        /** Never read yet: EcuService's 0 against the wall clock is due at once. */
        var lastTcu = Long.MIN_VALUE / 2
        /** (time, what) that stopped a running stream. */
        val stops = ArrayList<Pair<Long, String>>()
        /** (time, what) read while the stream was down anyway. */
        val quiet = ArrayList<Pair<Long, String>>()
        fun fragile() = StreamCare.fragile(rom, restarts.silentCount(rom), care)
        fun gap() = restarts.tcuGapMs(rom, TCU_EVERY)

        fun connect(t: Long) = codes.newConnection(t, fragile())

        /** A plain round at [t] (the loop's plain branch ends with checkCodes()). */
        fun plain(t: Long) {
            score.at(rom, false, t); score.sample()
            if (codes.due(t)) { codes.done(t); codes.found(t, false); quiet += t to "codes" }
        }

        /** The stream (re)started at [t]: the loop's `!client.streaming` branch before startStream. */
        fun start(t: Long, codesFound: Boolean = false) {
            if (fragile() && codes.due(t, streaming = false, fragile = true)) { codes.done(t); codes.found(t, codesFound); quiet += t to "codes" }
            if (StreamPlan.tcuBeforeStart(t, lastTcu, gap(), fragile(), manual)) { quiet += t to "tcu"; lastTcu = t + TCU_FIRST_READ_MS }
        }

        /** A frame at [t]; the turns after it. The cause when one of them stopped the stream, else null. */
        fun frame(t: Long): String? {
            score.at(rom, true, t); score.sample()
            val f = fragile()
            var stopped: String? = null
            if (StreamPlan.tcuInStream(t, lastTcu, gap(), f, manual)) {
                stopped = "tcu"
                lastTcu = t + if (stops.none { it.second == "tcu" } && quiet.none { it.second == "tcu" }) TCU_FIRST_READ_MS else TCU_READ_MS
            }
            // after the transmission's request the stream is down: the codes' look rides along
            if (codes.due(t, streaming = stopped == null, fragile = f)) { codes.done(t); if (stopped == null) stopped = "codes" else quiet += t to "codes" }
            stopped?.let { stops += t to it }
            return stopped
        }

        /** The stream started at [start] runs to [until] at one frame each [everyMs]: the first stop, or null. */
        fun run(start: Long, until: Long, everyMs: Long): Pair<Long, String>? {
            var t = start + FIRST_FRAME_MS
            while (t <= until) { frame(t)?.let { return t to it }; t += everyMs }
            return null
        }
    }

    // ---- B73CBUF9 2026-12-01, ROM 2F04207406, manual (log 06-08-31: init 12:57:08.255)

    @Test fun b73_theReplayPredictsBeta19sCodeLookAt308s() {
        val l = Loop(ROM_406, manual = true, care = false, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        l.connect(0)
        // plain rounds until the stream started (12:57:17.056): the 8 s look among them
        for (t in 300L until 8801L step 1000) l.plain(t)
        assertEquals(listOf(8300L to "codes"), l.quiet)
        val stop = l.run(8801, 400_000, 80)!!
        // 13:02:16.540 «stream stopped», 13:02:16.550 TX A8 00 00 00 8E…: the look every 5 min
        assertEquals("codes", stop.second)
        assertNear(308_285, stop.first)
    }

    @Test fun b73_withStreamCareTheStreamRunsTheWholeDrive() {
        val l = Loop(ROM_406, manual = true, care = true, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        l.connect(0)
        l.start(8801)
        // the first look before the stream, then none while it runs: to the drive's end (13:08:28.029, ECU silent)
        assertEquals(listOf(8801L to "codes"), l.quiet)
        assertEquals(null, l.run(8801, 679_774, 80))
        assertTrue(l.stops.isEmpty())
    }

    // ---- Q5255HMQ 2026-12-17, ROM 2F04207406, manual (log 12-02-48: init 08:14:15.144)

    @Test fun q52_theSameCutAt308sAndNoneWithStreamCare() {
        val old = Loop(ROM_406, manual = true, care = false, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        old.connect(0)
        // the 8 s look stopped the stream that had started at once: its restart fell silent (08:14:26.481, 11.3 s)
        assertEquals(8000L to "codes", old.run(1000, 11_337, 80)!!.let { (t, w) -> (t / 1000 * 1000) to w })
        // the stream again at 08:14:26.493, cut at 08:19:23.446 for the next look
        val cut = old.run(11_349, 400_000, 80)!!
        assertEquals("codes", cut.second)
        assertNear(308_302, cut.first)
        val care = Loop(ROM_406, manual = true, care = true, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        care.connect(0)
        care.start(1000)
        assertEquals(null, care.run(1000, 400_000, 80))
    }

    // ---- Z259PJUQ 2026-12-03, ROM 2F04207006, automatic (log 17-11-25: init 20:09:23.452)

    /** Each stream run of the log: started (TX stream), stopped (the next «stream stopped»), by what. */
    private val z259Runs = listOf(
        Triple(3_816L, 4_281L, "tcu"),    // 27.268 TX stream, 27.733 TX 80 18 F0 01 BF (the TCU's init, then its read)
        Triple(4_907L, 7_822L, "tcu"),    // 28.359 … 31.274
        Triple(8_235L, 8_702L, "codes"),  // 31.687 … 32.154 TX A8 00 00 00 8E (the 8 s look)
        Triple(10_094L, 11_120L, "tcu"),  // 33.546 … 34.572
        Triple(12_367L, 14_449L, "tcu"),  // 35.819 … 37.901
        Triple(14_866L, 17_797L, "tcu"),  // 38.318 … 41.249
        Triple(18_211L, 21_141L, "tcu"),  // 41.663 … 44.593; its restart at 45.011 fell silent (46.683)
    )

    @Test fun z259_theReplayPredictsBeta19sSevenStopsIn21s() {
        val l = Loop(ROM_006, manual = false, care = false, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        l.connect(0)
        for ((start, stop, why) in z259Runs) {
            val got = l.run(start, stop + 2_000, 64)!!
            assertEquals("stopped at ${got.first}", why, got.second)
            assertNear(stop, got.first)
        }
        assertEquals(7, l.stops.size)
    }

    @Test fun z259_withStreamCareOneTransmissionReadInThreeMinutesAndNoCodeLook() {
        val l = Loop(ROM_006, manual = false, care = true, restarts = StreamRestarts(clock = { 0L }), score = ModeScore())
        l.connect(0)
        // the first start (25.283, with the watched addresses): the codes and the transmission while the line is quiet
        l.start(1_831)
        assertEquals(listOf(1_831L to "codes", 1_831L to "tcu"), l.quiet)
        l.start(3_816)
        // what beta19 stopped seven times by 21.1 s runs on; the transmission's next turn three minutes after its
        // first (a minute until beta24: each of them was a chance for this ECU to fall silent)
        val first = l.run(3_816, 190_000, 194)!!
        assertEquals("tcu", first.second)
        assertTrue("${first.first}", first.first >= 1_831 + TCU_FIRST_READ_MS + StreamCare.TCU_GAP_MS)
        assertEquals(1, l.stops.size)
    }

    // ---- what the drives taught: B73CBUF9's two drives of 2026-12-01

    @Test fun b73_theFirstDriveTeachesTheScoreAndTheSecondKeepsItsStream() {
        var saved = ""
        val wall = longArrayOf(0L)
        val restarts = StreamRestarts(clock = { wall[0] })
        // drive one (log 01-30-33, init 07:55:25.612): the «ecu sample gaps» windows as they came, stream then plain
        val a = Loop(ROM_406, manual = true, care = true, restarts = restarts, score = ModeScore(load = { saved }, save = { saved = it }))
        for ((from, to, n) in B73_A_STREAM) evenly(from, to, n) { a.frame(it) }
        for ((from, to, n) in B73_A_PLAIN) evenly(from, to, n) { a.plain(it) }
        val s = a.score.rate(ROM_406, true)!!
        val p = a.score.rate(ROM_406, false)!!
        assertTrue("stream $s/s", s in 10.5..12.5)
        assertTrue("plain $p/s", p in 0.6..1.2)
        // drive two (log 06-08-31), five hours later: the score read back from the settings
        wall[0] = 5 * 3600_000L
        val score = ModeScore(load = { saved })
        assertEquals(true, score.preferStream(ROM_406))
        assertEquals(StreamPlan.Start(off = false, byScore = false), StreamPlan.atConnection(restarts.off(ROM_406), false, false, score.preferStream(ROM_406)))
        // had its restarts fallen silent anyway (the driver's «Ошибки» asking, 13:02:20.144 in the log): beta19 turned
        // the stream off for the drive; with what plain requests gave it the drive before, it stays
        val pause = RestartPause()
        assertEquals(1, restarts.silent(ROM_406, run = 0, frameSeen = true, ignored = 2))
        assertEquals(StreamPlan.AfterSilent.NOTED, StreamPlan.afterSilent(1, score.preferStream(ROM_406), 1))
        assertEquals(300L, pause.silent(ROM_406))
        restarts.streamed(ROM_406)
        assertEquals(2, restarts.silent(ROM_406, run = 0, frameSeen = true, ignored = 2))
        assertEquals(StreamPlan.AfterSilent.STAYS, StreamPlan.afterSilent(2, score.preferStream(ROM_406), 1))
        assertEquals(StreamPlan.AfterSilent.OFF, StreamPlan.afterSilent(2, null, 1))
        assertEquals(StreamPlan.AfterSilent.OFF, StreamPlan.afterSilent(2, true, StreamPlan.SILENT_IN_ROW_MAX))
        assertEquals(1000L, pause.silent(ROM_406))
    }

    @Test fun z259_itsOwnWindowsSayStreamToo() {
        // 20:07:49 / 20:08:49 plain (70, 63 in 60 s), 20:10:56 the stream with its interruptions (243 in 67 s)
        val m = ModeScore()
        evenly(0, 60_000, 70) { m.at(ROM_006, false, it); m.sample() }
        evenly(60_000, 120_000, 63) { m.at(ROM_006, false, it); m.sample() }
        evenly(120_000, 187_000, 243) { m.at(ROM_006, true, it); m.sample() }
        assertEquals(true, m.preferStream(ROM_006))
    }

    @Test fun theLoopAsksTheSameDecisions() {
        val src = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        for (call in listOf("StreamPlan.atConnection(", "StreamPlan.afterSilent(", "StreamPlan.streamAgain(", "StreamPlan.tcuInStream(",
            "StreamPlan.tcuBeforeStart(", "codeWatch.holdsStream(", "codeWatch.found(")) assertTrue(call, call in src)
    }

    private fun assertNear(expected: Long, got: Long) = assertTrue("expected about $expected, got $got", kotlin.math.abs(expected - got) <= 400)

    /** [n] events evenly in [from, to). */
    private fun evenly(from: Long, to: Long, n: Int, f: (Long) -> Unit) {
        for (i in 0 until n) f(from + (to - from) * i / n)
    }

    private companion object {
        const val ROM_406 = "2F04207406"
        const val ROM_006 = "2F04207006"
        const val TCU_EVERY = 3
        /** The first frame after a «TX stream»: 27.268 → 27.515 in Z259PJUQ's log. */
        const val FIRST_FRAME_MS = 250L
        /** The transmission's read, from its request to the stream's start: 37.901 → 38.2 (its init the first time: 27.733 → 28.27). */
        const val TCU_READ_MS = 330L
        const val TCU_FIRST_READ_MS = 540L

        /** B73CBUF9 2026-12-01 07:55 drive: (from, to, samples), ms after the init; the stream's windows… */
        val B73_A_STREAM = listOf(Triple(60_953L, 120_953L, 718), Triple(121_019L, 181_019L, 718), Triple(181_023L, 241_023L, 717),
            Triple(241_025L, 301_025L, 712))
        /** … and plain requests' after the cut (the mixed 08:01:26 window left out). */
        val B73_A_PLAIN = listOf(Triple(362_033L, 422_033L, 62), Triple(422_058L, 482_058L, 48), Triple(482_594L, 543_594L, 40),
            Triple(543_647L, 604_647L, 57), Triple(605_240L, 666_240L, 61), Triple(667_056L, 729_056L, 61), Triple(729_065L, 790_065L, 60),
            Triple(790_706L, 850_706L, 63), Triple(851_117L, 911_117L, 53), Triple(911_893L, 971_893L, 43))
    }
}
