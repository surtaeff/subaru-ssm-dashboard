package kg.forester.sg

import kg.forester.sg.service.Alerts
import kg.forester.sg.service.Analyzer
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.MemoryRuleStore
import kg.forester.sg.service.RuleInput
import kg.forester.sg.service.SlowRound
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The misfire counters in the slow round (integration of wip/sensors with the poll loop): every plain round had them,
 * 4 bytes an address on the K-line, 13–16 % more time a round on a 2005+ ECU. Now about once a second where a request
 * asks for the whole list (CAN); the K-line's and the ELM327's go in turns since beta28 (SlowPollTest).
 */
class SlowRoundTest {
    /** A K-line base list (MSK992LU's, Legacy BP), a ticked value (0x199) and the four counters of a four. */
    private val base = intArrayOf(
        0x08, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1C, 0x20, 0x22, 0x23, 0x24, 0x09, 0x0A, 0x46, 0x30,
        0x29, 0x0D, 0x3C, 0x3A, 0xFA, 0x28, 0x3D, 0x3E, 0x3F, 0x40, 0x41, 0x63, 0x65,
    )
    private val counters = setOf(0xCE, 0xCF, 0xD8, 0xD9)
    private val read = base + intArrayOf(0x199) + counters.toIntArray()

    @Test fun theFirstRoundAsksThem() {
        assertArrayEquals(read, SlowRound().plan(read, counters, 5_000L))
    }

    @Test fun theRoundsInBetweenLeaveThemOutAndKeepTheRest() {
        val r = SlowRound()
        r.plan(read, counters, 5_000L); r.answered()
        for (t in longArrayOf(5_300L, 5_600L, 5_900L)) {
            val ask = r.plan(read, counters, t)
            assertTrue(ask.none { it in counters })
            // everything else, the ticked value too, in the list's own order
            assertEquals(read.filter { it !in counters }, ask.toList())
            r.answered()
        }
        assertArrayEquals(read, r.plan(read, counters, 6_000L))
    }

    @Test fun aRoundWithoutAnAnswerLeavesThemDue() {
        val r = SlowRound()
        r.plan(read, counters, 5_000L); r.answered()
        assertTrue(r.plan(read, counters, 6_100L).any { it in counters })
        r.lost()
        assertTrue(r.plan(read, counters, 6_500L).any { it in counters })
        // a round that never answered at all doesn't count as read either
        assertTrue(r.plan(read, counters, 6_900L).any { it in counters })
        r.answered()
        assertTrue(r.plan(read, counters, 7_200L).none { it in counters })
    }

    @Test fun noSlowOnesNoChange() {
        val r = SlowRound()
        repeat(5) { assertArrayEquals(read, r.plan(read, emptySet(), 5_000L + it * 100L)); r.answered() }
    }

    /**
     * Rounds of 150 ms (CAN) to 950 ms (a slow K-line, a long list), each a little longer or shorter: the counters are
     * read at least every 2 s, and most rounds of a K-line leave them out (a lost round: see above).
     */
    @Test fun theyAreStillReadAtLeastEveryTwoSeconds() {
        for (roundMs in listOf(150L, 250L, 400L, 600L, 950L)) {
            val r = SlowRound()
            var t = 1_000L
            var lastRead = -1L
            var maxGap = 0L
            var with = 0
            val rounds = 400
            for (i in 0 until rounds) {
                val ask = r.plan(read, counters, t)
                val asked = ask.any { it in counters }
                t += roundMs + (i * 37 % 50)
                r.answered()
                if (asked) {
                    with++
                    if (lastRead >= 0) maxGap = maxOf(maxGap, t - lastRead)
                    lastRead = t
                }
            }
            assertTrue("round $roundMs ms: read $maxGap ms apart", maxGap in 1..2_000)
            if (roundMs <= 400) assertTrue("round $roundMs ms: $with of $rounds with them", with * 2 < rounds)
        }
    }

    @Test fun theSlowRolesAreTheMisfireCountersOnly() {
        assertEquals(listOf("mf1", "mf2", "mf3", "mf4", "mf5", "mf6"), EngineGuard.SLOW_ROLES)
        assertEquals(EngineGuard.MISFIRE_IDS.size, EngineGuard.SLOW_ROLES.size)
    }

    /** The plain round of EcuService leaves them for later in both of its ways to read the ticked values. */
    @Test fun thePlainRoundUsesTheSlowRound() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val plain = svc.substringAfter("ecuWatch.refresh()\n                // the misfire counters").substringBefore("dynoPoll.noteFull(snap, now)")
        assertTrue("the plain round's slow ones", "slowRound.later(ecuWatch.onlyOf(guard.slowRoles())" in plain)
        // not where the requests go in turns (the K-line, a cable of one address per request): SlowPoll has their pace
        assertTrue(Regex("""val later = if \(turns\) emptySet\(\) else slowRound\.later""").containsMatchIn(plain))
        assertTrue("left out of the joined request", "it !in addrs && it !in later" in plain)
        assertTrue("left out of the read apart", "ecuWatch.pollAlongside(client, read, raw, later, round.asked, round.got)" in plain)
        assertTrue("a read with them counts", "slowRound.answered()" in plain)
        // the guard reads them every sample from Repo.rrValues, which keeps the last value in between
        val guard = File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText()
        assertTrue("fun slowRoles(): List<RrParam> = SLOW_ROLES.mapNotNull { roles[it] }" in guard)
    }

    // --- MisfireWatch at the slow round's rate: the counters change once a second, the samples in between repeat them

    private class Run {
        val said = ArrayList<Pair<String, String>>()
        private val last = HashMap<String, Long>()
        var now = 1_000_000_000L
        val a = Analyzer(MemoryRuleStore(), { id, text, _: Alerts.Level, cooldown: Long ->
            if (last[id]?.let { now - it < cooldown } != true) { last[id] = now; said += id to text }
        }) { }
        fun feed(seconds: Int, input: (Long) -> RuleInput) { repeat(seconds * 4) { now += 250; a.process(input(now)) } }
        fun said(id: String) = said.filter { it.first == id }
    }

    private fun idle(t: Long) = EcuSnapshot(
        timeMs = t, coolantC = 90, rpm = 750, speedKmh = 0, timingDeg = 15f, intakeC = 25, mafGs = 2.6f, throttlePct = 0f,
        batteryV = 14.1f, injPwMs = 2.4f, atmKpa = 95f, mapKpa = 33f, afCorrPct = 0f, afLearnPct = 1f, lambda = 1f,
    )

    /**
     * Cylinder 2 at 7 a minute: read every 250 ms or once in 1.75 s (the value in between is the last read, as
     * Repo.rrValues keeps it), the same warning.
     */
    @Test fun theMisfireWatchCountsTheSameAtTheSlowRate() {
        for (everySamples in listOf(1, 7)) {
            val r = Run()
            r.feed(60) { RuleInput(idle(it), misfires = listOf(0, 0, 0, 0)) }
            var i = 0
            var shown = listOf(0, 0, 0, 0)
            r.feed(60) {
                // the counter's true value: one more every 2 s for 14 s, then still
                val n = minOf(i / 8, 7)
                if (i % everySamples == 0) shown = listOf(0, n, 0, 0)
                i++
                RuleInput(idle(it), misfires = shown)
            }
            val said = r.said("misfire")
            assertEquals("read every $everySamples samples", 1, said.size)
            assertTrue(said[0].second, "цилиндре 2" in said[0].second)
        }
    }

    /** A dead cylinder at revs, read 2 s apart: far more than a step in one read, still that cylinder's. */
    @Test fun aDeadCylinderReadTwoSecondsApartIsStillOne() {
        val r = Run()
        r.feed(60) { RuleInput(idle(it), misfires = listOf(0, 0, 0, 0)) }
        var i = 0
        var shown = listOf(0, 0, 0, 0)
        r.feed(30) {
            if (i % 8 == 0) shown = listOf(0, 0, minOf(255, i * 10), 1)
            i++
            RuleInput(idle(it), misfires = shown)
        }
        val said = r.said("misfire")
        assertFalse(said.isEmpty())
        assertTrue(said[0].second, "цилиндре 3" in said[0].second)
    }
}
