package kg.forester.sg

import kg.forester.sg.service.CodeParts
import kg.forester.sg.service.CodeWatch
import kg.forester.sg.service.StreamPlan
import kg.forester.sg.ui.ChartLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The look at the codes beside a running stream. SVCDLGHS (2026-12-28, 16:01:25): four requests in the transmission's
 * stop, two seconds without a value, and a hole in all four graphs of «Динамика» every five minutes.
 */
class CodePartsTest {
    private val ecu = (0x8E..0xAD).toList() + (0xF0..0xF3) + (0x123..0x12A) + (0x150..0x154) + (0x160..0x164)
    private val tcu = (0x8E..0xAD).toList() + (0xF0..0xF3) + (0x123..0x12A) + (0x160..0x164)

    private fun CodeParts.readAll(from: Long, answer: (CodeParts.Part) -> ByteArray?): Pair<List<CodeParts.Part>, CodeParts.After> {
        val asked = ArrayList<CodeParts.Part>()
        var now = from
        while (true) {
            now += CodeParts.RAN_MS
            val p = next(now, CodeParts.RAN_MS)!!
            asked += p
            val after = take(now, p, answer(p))
            if (after != CodeParts.After.MORE) return asked to after
        }
    }

    @Test fun everyAddressIsAskedOnceTheEngineFirst() {
        val c = CodeParts()
        assertTrue(c.start(0L, ecu, tcu))
        val (asked, after) = c.readAll(0L) { ByteArray(it.addrs.size) }
        assertEquals(CodeParts.After.DONE, after)
        assertEquals(ecu, asked.filter { !it.tcu }.flatMap { it.addrs.toList() })
        assertEquals(tcu, asked.filter { it.tcu }.flatMap { it.addrs.toList() })
        assertEquals("the engine's before the gearbox's", asked.sortedBy { it.tcu }, asked)
        assertFalse(c.going)
    }

    /** The stop, one part, the stream's start with as much as any car has streamed and its first frame: no hole in a graph. */
    @Test fun aPartIsNoHoleInTheGraphs() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        val (asked, _) = c.readAll(0L) { ByteArray(it.addrs.size) }
        val longest = asked.maxOf { it.addrs.size }
        val partMs = (3 * longest + 7 + longest + 6) * 10_000L / 4800
        val restartMs = StreamPlan.frameWaitMs(58, run = 0, tries = 0, seen = true, lossy = false) - StreamPlan.FIRST_FRAME_MARGIN_MS
        // 190 ms from the last frame to the request in the log, and 50 for a unit that is slow about it
        val hole = 190 + partMs + restartMs + 50
        assertTrue("$hole ms", hole < ChartLines.MIN_BREAK_MS)
    }

    @Test fun theStreamRunsBetweenTwoParts() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        assertNull("just started", c.next(100L, 100L))
        assertNull(c.next(CodeParts.RAN_MS - 1, CodeParts.RAN_MS - 1))
        val p = c.next(CodeParts.RAN_MS, CodeParts.RAN_MS)
        assertNotNull(p)
        assertEquals(CodeParts.After.MORE, c.take(CodeParts.RAN_MS, p!!, ByteArray(p.addrs.size)))
        assertNull("the stream has just started again", c.next(CodeParts.RAN_MS + 500, 300L))
    }

    /** «АКПП» open: the transmission's turn every 3 s, the stream never runs that long. The look must end all the same. */
    @Test fun aStreamThatNeverRunsLongDoesNotHoldTheLookForGood() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        assertNull(c.next(CodeParts.LATE_MS - 1, 2_000L))
        val p = c.next(CodeParts.LATE_MS, 2_000L)!!
        c.take(CodeParts.LATE_MS, p, ByteArray(p.addrs.size))
        assertNull("counted anew from the last part", c.next(CodeParts.LATE_MS + 1_000, 2_000L))
        assertNotNull(c.next(2 * CodeParts.LATE_MS, 2_000L))
        val parts = CodeParts().apply { start(0L, ecu, tcu) }.readAll(0L) { ByteArray(it.addrs.size) }.first.size
        assertTrue("$parts parts end before the next look", parts * CodeParts.LATE_MS < CodeWatch.EVERY_MS)
    }

    @Test fun whatWasReadIsKeptByUnit() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        c.readAll(0L) { p -> ByteArray(p.addrs.size) { i -> if (p.addrs[i] == 0x154) 0x80.toByte() else if (p.tcu && p.addrs[i] == 0x8E) 1 else 0 } }
        assertEquals(ecu.toSet(), c.engine!!.keys)
        assertEquals("a byte, not a signed one", 0x80, c.engine!![0x154])
        assertEquals("the same address of the other unit", 0, c.engine!![0x8E])
        assertEquals(1, c.gearbox!![0x8E])
    }

    @Test fun aLostEngineAnswerEndsTheLook() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        val (asked, after) = c.readAll(0L) { null }
        assertEquals(CodeParts.After.LOST, after)
        assertEquals(1, asked.size)
        assertFalse(c.going)
        assertNull(c.engine)
    }

    @Test fun aLostGearboxAnswerLeavesTheEnginesWord() {
        val c = CodeParts().apply { start(0L, ecu, tcu) }
        val (asked, after) = c.readAll(0L) { if (it.tcu) null else ByteArray(it.addrs.size) }
        assertEquals(CodeParts.After.DONE, after)
        assertEquals("not asked again", 1, asked.count { it.tcu })
        assertEquals(ecu.toSet(), c.engine!!.keys)
        assertNull("not known, not «none»", c.gearbox)
    }

    @Test fun anAnswerTooShortIsNoAnswer() {
        val c = CodeParts().apply { start(0L, ecu, null) }
        val p = c.next(CodeParts.RAN_MS, CodeParts.RAN_MS)!!
        assertEquals(CodeParts.After.LOST, c.take(CodeParts.RAN_MS, p, ByteArray(p.addrs.size - 1)))
    }

    @Test fun aManualCarHasOnlyTheEngine() {
        val c = CodeParts().apply { start(0L, ecu, null) }
        val (asked, after) = c.readAll(0L) { ByteArray(it.addrs.size) }
        assertEquals(CodeParts.After.DONE, after)
        assertTrue(asked.none { it.tcu })
        assertNull(c.gearbox)
    }

    /** A unit whose table has no codes: nothing to ask, and that is «none», as on the whole look. */
    @Test fun nothingToAsk() {
        val c = CodeParts()
        assertFalse(c.start(0L, emptyList(), null))
        assertFalse(c.going)
        assertEquals(emptyMap<Int, Int>(), c.engine)
    }

    /** The link gone, the stream off or the ECU found fragile in the middle: the look is made whole, now, not in five minutes. */
    @Test fun aLookCutShortIsMadeAgain() {
        val c = CodeParts()
        assertFalse("none going", c.drop())
        c.start(0L, ecu, tcu)
        assertTrue(c.drop())
        assertFalse(c.going)
        assertNull(c.next(CodeParts.LATE_MS, CodeParts.RAN_MS))
        val w = CodeWatch()
        w.newConnection(0L)
        w.done(CodeWatch.FIRST_MS)
        assertFalse(w.due(CodeWatch.FIRST_MS + 20_000))
        w.cutShort(CodeWatch.FIRST_MS + 20_000)
        assertTrue(w.due(CodeWatch.FIRST_MS + 20_000))
    }

    /** The watched ones read apart don't go into a stop for the codes, unless their list is new. */
    @Test fun theWatchedOnesWaitForTheNextStop() {
        assertTrue(StreamPlan.watchAtStart(60_000L, newList = false))
        assertFalse(StreamPlan.watchAtStart(60_000L, newList = false, codesStop = true))
        assertTrue(StreamPlan.watchAtStart(0L, newList = true, codesStop = true))
    }
}
