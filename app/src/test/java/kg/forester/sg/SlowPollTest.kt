package kg.forester.sg

import kg.forester.sg.service.SlowPoll
import kg.forester.sg.ssm.EcuParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The turns of plain requests on a cable of one address per request (ELM327), and what both cables share. */
class SlowPollTest {
    private val read = intArrayOf(
        0x08, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1C, 0x20, 0x22, 0x23, 0x24, 0x09, 0x0A, 0x46, 0x30,
        0x29, 0x0D, 0x3C, 0x3A, 0xFA, 0xF9, 0x199, 0x65, 0x28,
    )

    /** Rounds of [p] over [list], each answer at once 95 ms an address after its request; the clock moves on. */
    private class Drive(val p: SlowPoll, val list: IntArray, var now: Long = 100_000L, val msFor: (Int) -> Long = { it * 95L }) {
        val readAt = HashMap<Int, Long>()
        var worst = HashMap<Int, Long>()
        var last = ByteArray(0)
        var ms = 0L
        fun round(answered: Boolean = true, value: Int = 0): IntArray {
            val ask = p.plan(list, now)
            ms = msFor(ask.size)
            now += ms
            if (!answered) return ask
            last = p.fill(list, ask, ByteArray(ask.size) { (ask[it] + value).toByte() }, now)
            for (a in ask) { readAt[a]?.let { worst[a] = maxOf(worst[a] ?: 0L, now - it) }; readAt[a] = now }
            return ask
        }
    }

    @Test fun theFirstRoundReadsEverything() {
        assertArrayEquals(read, SlowPoll().plan(read, 1_000L))
    }

    @Test fun laterRoundsAskThePriorityAndASlice() {
        val d = Drive(SlowPoll(), read)
        d.round()
        repeat(8) {
            val ask = d.round()
            val hot = read.filter { d.p.everyRound(it) }
            assertTrue(hot.all { it in ask })
            // (none at all right after the whole list was read: nothing is due yet)
            assertTrue("${ask.size}", ask.size - hot.size in 0..SlowPoll.SLICE)
            // in the list's own order: the answer's bytes come in the request's
            assertEquals(read.filter { it in ask }, ask.toList())
        }
    }

    /** The needles, the mixture and the timing in every round; the relative boost and the pulse width only where they are all there is. */
    @Test fun whatIsInEveryRoundOfASlowCable() {
        val d = Drive(SlowPoll(), read)
        d.round()
        for (a in intArrayOf(0x0E, 0x0F, 0x10, 0x15, 0x29, 0x0D, 0x13, 0x14, 0x46, 0x11, 0x22)) assertTrue("%02X".format(a), d.p.everyRound(a))
        assertFalse(d.p.everyRound(EcuParams.BOOST))
        assertFalse(d.p.everyRound(EcuParams.INJ_PW))
        // no barometer: the boost comes from 0x24; no MAF: the fuel from the injectors
        val bare = read.filter { it != EcuParams.ATM && it != EcuParams.MAF_H && it != EcuParams.MAF_L }.toIntArray()
        val b = Drive(SlowPoll(), bare)
        b.round()
        assertTrue(b.p.everyRound(EcuParams.BOOST) && b.p.everyRound(EcuParams.INJ_PW))
    }

    @Test fun everyAddressComesRoundAndValuesStayInBetween() {
        val d = Drive(SlowPoll(), read)
        d.round()
        val from = HashMap<Int, Int>()
        for (round in 1..30) {
            d.round(value = round).forEach { from[it] = round }
            read.forEachIndexed { i, a -> assertEquals((a + (from[a] ?: 0)).toByte(), d.last[i]) }
        }
        assertTrue(read.all { it in from })
        // the coolant and the rest of the slow ones within 8 s even at 1.4 s a round
        assertTrue("${d.worst}", d.worst.values.all { it <= 8_000L })
    }

    @Test fun twoByteValuesAreAskedTogether() {
        val list = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, 0x100, 0x101, 0x200)
        val d = Drive(SlowPoll(slice = 1), list)
        d.round()
        val asks = List(20) { d.round() }
        assertTrue(asks.all { (0x100 in it) == (0x101 in it) })
        assertTrue(asks.any { 0x100 in it } && asks.any { 0x200 in it })
    }

    @Test fun aShortListIsReadWhole() {
        val list = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.COOLANT, EcuParams.BATTERY)
        val d = Drive(SlowPoll(), list)
        repeat(3) { assertArrayEquals(list, d.round()) }
        assertEquals(1, d.p.rounds(list))
        assertEquals(1, d.p.shortRounds(list))
    }

    @Test fun anAddressNewToTheListIsReadAtOnce() {
        val d = Drive(SlowPoll(), read)
        d.round(); d.round()
        val more = read + 0x300
        assertArrayEquals(more, d.p.plan(more, d.now))
    }

    /** The knock pair in every round here: a round is 1.5 to 2 s already. */
    @Test fun theRomsOwnKnockAndBoostComeEveryRound() {
        val fbkc = IntArray(4) { 0xFF8000 + it }
        val map = IntArray(4) { 0xFF9000 + it }
        val list = read + fbkc + map
        val p = SlowPoll()
        p.wants = SlowPoll.Wants(knock = fbkc.toSet() + 0x199, pressure = map.toSet(), together = listOf(fbkc, map))
        val d = Drive(p, list)
        d.round()
        repeat(5) {
            val ask = d.round()
            assertTrue((fbkc + map + 0x199).all { it in ask })
            // the standard bytes of the same two need no hurry then
            assertFalse(p.everyRound(EcuParams.KNOCK) || p.everyRound(EcuParams.MAP))
        }
    }

    /** A round without an answer leaves the values their age: what gets too old is asked at once, a long break asks for all. */
    @Test fun aLostRoundLeavesNothingTooOld() {
        val d = Drive(SlowPoll(), read)
        repeat(6) { d.round() }
        d.round(answered = false)
        assertTrue(d.p.plan(read, d.now).size < read.size)
        assertArrayEquals(read, d.p.plan(read, d.now + SlowPoll.BREAK_MS + 1))
        d.p.forget()
        assertArrayEquals(read, d.p.plan(read, d.now))
    }

    /** A very slow adapter (0.3 s an address, a whole round of 8 s): still in turns, not everything as too old each time. */
    @Test fun aVerySlowAdapterStillGoesInTurns() {
        val d = Drive(SlowPoll(), read, msFor = { it * 300L })
        d.round(); d.round()
        repeat(20) { assertTrue(d.round().size < read.size) }
    }

    @Test fun aListGoingBackAndForthStillComesRound() {
        val p = SlowPoll()
        val more = read + intArrayOf(0x500)
        var now = 50_000L
        p.fill(more, p.plan(more, now), ByteArray(more.size), now)
        val seen = HashSet<Int>()
        repeat(20) { i ->
            val list = if (i % 2 == 0) more else read
            val ask = p.plan(list, now)
            seen += ask.toList()
            now += 1_400L
            p.fill(list, ask, ByteArray(ask.size), now)
        }
        assertTrue(read.all { it in seen })
    }

    @Test fun theTransmissionKeepsItsPaceInTime() {
        val d = Drive(SlowPoll(), read)
        d.round(); d.round()
        assertTrue(d.p.shortRounds(read) in 1..2)
    }
}
