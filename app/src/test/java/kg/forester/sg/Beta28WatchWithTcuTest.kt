package kg.forester.sg

import kg.forester.sg.service.StreamPlan
import kg.forester.sg.service.TcuCalm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The watched parameters an ECU doesn't take in its stream are read in the stop the transmission makes anyway
 * (4QGQ9K3N on beta27: 35 addresses stream, 46 are met with silence, so the stream stopped about four times a minute).
 */
class Beta28WatchWithTcuTest {
    @Test fun noStopOfTheirOwnWhileTheTransmissionHasItsTurns() {
        assertFalse(StreamPlan.watchApartDue(true, 30_001, fragile = false, withTcu = true))
        assertFalse(StreamPlan.watchApartDue(true, 45_001, fragile = false, withTcu = true))
        assertTrue("no turn came", StreamPlan.watchApartDue(true, 60_001, fragile = false, withTcu = true))
        assertTrue("a manual gearbox has no turns", StreamPlan.watchApartDue(true, 30_001, fragile = false))
        assertFalse("a fragile ECU as before", StreamPlan.watchApartDue(true, 179_000, fragile = true, withTcu = true))
        assertTrue(StreamPlan.WATCH_WITH_TCU_MS > TcuCalm.GAP_MOVING_MS)
        assertTrue(StreamPlan.WATCH_AT_START_MS < TcuCalm.EVENT_GAP_MS)
    }

    /** The turns of the transmission in that log, seconds from the first: the stops with the rule as it was and as it is. */
    @Test fun aThirdOfTheStopsLessOnThatDrive() {
        fun stops(turns: List<Long>, withTcu: Boolean, atStartMs: Long): Pair<Int, Long> {
            var read = 0L; var n = 0; var oldest = 0L
            var now = 0L
            var next = 0
            while (next < turns.size) {
                now += 100
                val turn = now >= turns[next] * 1000
                val apart = !turn && StreamPlan.watchApartDue(true, now - read, fragile = false, withTcu = withTcu)
                if (!turn && !apart) continue
                n++
                if (turn) next++
                if (apart || now - read >= atStartMs) { oldest = maxOf(oldest, now - read); read = now }
            }
            return n to oldest
        }
        // in town a turn every 15 s, then a steady road (45 s), then town again
        val turns = (1..12).map { it * 15L } + (1..4).map { 180 + it * 45L } + (1..12).map { 360 + it * 15L }
        val (was, _) = stops(turns, withTcu = false, atStartMs = 20_000L)
        val (now, oldest) = stops(turns, withTcu = true, atStartMs = StreamPlan.WATCH_AT_START_MS)
        assertEquals("only the transmission's own", turns.size, now)
        assertTrue("was $was", was > now)
        assertTrue("never older than a turn on a steady road: $oldest", oldest <= 45_100L)
    }

    @Test fun onlyWhatTheStreamDidNotBringIsAskedFor() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        assertTrue("withTcu = Repo.settings.gearbox != \"mt\" && Repo.tcu.value != null" in svc)
        assertTrue("if (had != null) ecuWatch.pollAlongside(client, had.first, had.second) else ecuWatch.poll(client)" in svc)
        // a frame of another list (the dyno's short one) or an old one is not taken for it
        assertTrue("it.first === was && load.startMs - it.third in 0L..FRAME_FRESH_MS" in svc)
        assertEquals("only the whole frames are kept", 1, Regex("load\\.frame = Triple\\(").findAll(svc).count())
    }
}
