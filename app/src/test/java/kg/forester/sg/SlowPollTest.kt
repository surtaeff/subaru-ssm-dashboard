package kg.forester.sg

import kg.forester.sg.service.SlowPoll
import kg.forester.sg.ssm.EcuParams
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlowPollTest {
    /** VWBNW9VF's list (JDM Legacy GT 2008 over a Bluetooth ELM327), in its order. */
    private val read = intArrayOf(
        0x08, 0x0E, 0x0F, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x1C, 0x20, 0x22, 0x23, 0x24, 0x09, 0x0A, 0x46, 0x30,
        0x29, 0x0D, 0x3C, 0x3A, 0xFA, 0xF9, 0x199, 0x65, 0x28,
    )
    private val prio = read.filter { it in SlowPoll.PRIORITY }

    private fun answer(asked: IntArray, round: Int) = ByteArray(asked.size) { (asked[it] + round).toByte() }

    @Test fun theFirstRoundReadsEverything() {
        val p = SlowPoll()
        assertArrayEquals(read, p.plan(read))
    }

    @Test fun laterRoundsAskThePriorityAndASlice() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        val ask = p.plan(read)
        assertTrue(prio.all { it in ask })
        val rest = ask.filter { it !in SlowPoll.PRIORITY }
        assertTrue("${rest.size}", rest.size in SlowPoll.SLICE..SlowPoll.SLICE + 2)
        assertTrue("${ask.size}", ask.size <= prio.size + SlowPoll.SLICE + 2 && ask.size < read.size * 3 / 4)
        // in the list's own order
        assertEquals(read.filter { it in ask }, ask.toList())
    }

    @Test fun everyAddressComesRoundAndValuesStayInBetween() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        val fresh = HashMap<Int, Int>()
        for (round in 1..p.rounds(read)) {
            val ask = p.plan(read)
            val all = p.fill(read, ask, answer(ask, round))
            ask.forEach { fresh[it] = round }
            read.forEachIndexed { i, a -> assertEquals((a + (fresh[a] ?: 0)).toByte(), all[i]) }
        }
        assertTrue(read.all { it in fresh })
    }

    @Test fun twoByteValuesAreAskedTogether() {
        val p = SlowPoll(slice = 1)
        val list = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, 0x100, 0x101, 0x200)
        p.fill(list, list, ByteArray(list.size))
        repeat(4) {
            val ask = p.plan(list)
            assertEquals(0x100 in ask, 0x101 in ask)
        }
    }

    @Test fun aShortListIsReadWhole() {
        val p = SlowPoll()
        val list = intArrayOf(EcuParams.RPM_H, EcuParams.RPM_L, EcuParams.COOLANT, EcuParams.BATTERY)
        p.fill(list, list, ByteArray(list.size))
        assertArrayEquals(list, p.plan(list))
        assertEquals(1, p.rounds(list))
    }

    @Test fun anAddressNewToTheListIsReadAtOnce() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        val more = read + 0x300
        assertArrayEquals(more, p.plan(more))
    }

    @Test fun mixtureAndTimingComeEveryRound() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        val ask = p.plan(read)
        assertTrue(EcuParams.AF_SENSOR in ask && EcuParams.TIMING in ask)
    }

    @Test fun theRomsOwnPedalValuesComeEveryRound() {
        val p = SlowPoll()
        val fbkc = intArrayOf(0xFF8000, 0xFF8001, 0xFF8002, 0xFF8003)
        val list = read + fbkc
        p.alsoEvery = fbkc.toSet()
        p.fill(list, list, ByteArray(list.size))
        repeat(5) { assertTrue(fbkc.all { it in p.plan(list) }) }
    }

    @Test fun aLostRoundLeavesNothingOld() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        p.plan(read)
        p.forget()
        assertArrayEquals(read, p.plan(read))
    }

    @Test fun aListGoingBackAndForthStillComesRound() {
        val p = SlowPoll()
        val more = read + intArrayOf(0x500)
        p.fill(more, more, ByteArray(more.size))
        val seen = HashSet<Int>()
        repeat(20) { i -> seen += p.plan(if (i % 2 == 0) more else read).toList() }
        assertTrue(read.all { it in seen })
    }

    @Test fun theTransmissionKeepsItsPaceInTime() {
        val p = SlowPoll()
        p.fill(read, read, answer(read, 0))
        p.plan(read)
        assertTrue(p.shortRounds(read) in 1..2)
    }
}
