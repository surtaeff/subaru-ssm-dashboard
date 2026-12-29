package kg.forester.sg

import kg.forester.sg.service.EngineGuard
import kg.forester.sg.service.StreamExtras
import kg.forester.sg.service.StreamMoreMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gaps in the charts of SVCDLGHS (Legacy GT JDM 2004, ROM 2F04505406, log of 2026-12-28). */
class Beta37Test {
    private val mmHg = 0.1333224f

    /** With the throttle closed the ROM asks for 345–364 mmHg absolute: 52 to 55 kPa below the atmosphere, and the line was empty there. */
    @Test fun aTargetInVacuumIsATarget() {
        for (raw in listOf(346.1f, 352.3f, 363.5f)) assertEquals(raw * mmHg - 101f, EngineGuard.targetKpa(raw * mmHg, "kPa absolute", 101f, false)!!, 0.01f)
        assertEquals(-60f, EngineGuard.targetKpa(-0.6f, "bar relative", 101f, false)!!, 0.01f)
    }

    /** An address the ROM doesn't fill reads 0: no target at the sea nor in the mountains. */
    @Test fun aZeroIsNoTargetAtAnyHeight() {
        for (atm in listOf(101f, 85f, 70f, 55f)) {
            assertNull("$atm", EngineGuard.targetKpa(0f, "kPa absolute", atm, false))
            assertNull("$atm", EngineGuard.targetKpa(-atm, "kPa relative", atm, false))
        }
    }

    private var saved = ""
    private var now = 1_798_500_000_000L
    private fun memory() = StreamMoreMemory(load = { saved }, save = { saved = it }, clock = { now })
    private val list = intArrayOf(0x3B, 0x65, 0xFFA304, 0xFFA618)

    /** The search costs four silences of up to 2.6 s: once for an ECU and its list, not at each start of the app. */
    @Test fun whatStreamsIsKnownAfterARestartOfTheApp() {
        memory().found("2F04505406", list, 5, 8)
        assertEquals(5 to 8, memory().of("2F04505406", list))
        assertEquals("the order of the list is no other list", 5 to 8, memory().of("2f04505406", list.reversedArray()))
        assertNull(memory().of("2F04505406", list + 0x3D))
        assertNull(memory().of("3C04504316", list))
        val next = StreamExtras().apply { moreKnown(5, 8) }
        assertEquals("no search, at once with what is known", 5, next.moreRoom(20, fragile = false))
    }

    @Test fun nothingIsWrittenForTheSameAgain() {
        val m = memory()
        m.found("A", list, 5, 8)
        saved = "mark"
        m.found("A", list, 5, 8)
        assertEquals("mark", saved)
        m.found("A", list, 7, 8)
        assertNotEquals("mark", saved)
    }

    /** One silence may have been the ECU's own: the search is made anew after two weeks, and after the switch or a mute stream. */
    @Test fun itIsForgotten() {
        memory().found("A", list, 5, 8); memory().found("B", list, 9, 0)
        now += StreamMoreMemory.KEEP_MS - 1
        assertEquals(5 to 8, memory().of("A", list))
        now += 2
        assertNull(memory().of("A", list))
        now -= 2
        memory().forget("a")
        assertNull(memory().of("A", list)); assertEquals(9 to 0, memory().of("B", list))
        memory().clear()
        assertNull(memory().of("B", list))
    }

    /** Head units start with a clock of years ago until the GPS sets it: what was found then stays found. */
    @Test fun aClockThatJumpsLosesNothingForGood() {
        now = 0L
        memory().found("A", list, 5, 8)
        assertEquals(5 to 8, memory().of("A", list))
        now = 1_798_500_000_000L
        assertNull(memory().of("A", list))
        memory().found("A", list, 5, 8)
        assertEquals(5 to 8, memory().of("A", list))
    }

    @Test fun onlyTheLastFewAreKept() {
        repeat(20) { now += 1000; memory().found("ROM$it", list, it + 1, 0) }
        assertEquals(20 to 0, memory().of("ROM19", list))
        assertNull(memory().of("ROM0", list))
        assertTrue(saved.split(',').size <= StreamMoreMemory.MAX)
    }

    @Test fun aBrokenRecordIsNoRecord() {
        memory().found("A", list, 5, 8)
        val good = saved
        assertEquals("$good,x,,", 5 to 8, memory().also { saved = "$good,x,," }.of("A", list))
        for (s in listOf("", "x", ",,,", good.substringBefore('@'), good.replace("5/8", "-5/8"), good.replace("5/8", "5"), good.replace("5/8", "99999999999/8"), good.replace("=", ""))) {
            saved = s
            assertNull(s, memory().of("A", list))
        }
    }

    /** Nothing beside the guard's few streamed: known too, or the whole search is made at every start for nothing. */
    @Test fun thatNothingMoreStreamsIsKnownToo() {
        memory().found("A", list, 0, 3)
        assertEquals(0 to 3, memory().of("A", list))
        val x = StreamExtras().apply { moreKnown(0, 3) }
        assertTrue(x.guardIn())
        assertEquals(0, x.moreRoom(20, fragile = false))
        // nothing found out yet: no record
        memory().found("B", list, 0, 0)
        assertNull(memory().of("B", list))
        assertFalse(StreamExtras().apply { moreKnown(0, 0) }.dropped)
    }
}
