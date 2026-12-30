package kg.forester.sg

import kg.forester.sg.data.RevLights
import kg.forester.sg.data.ShiftNow
import kg.forester.sg.data.ShiftStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Beta41Test {
    /** A phone that froze the process in the background (a log of 2026-12-30): the log said the main thread was blocked for 49 s. */
    @Test fun aFrozenProcessIsNoStall() {
        val c = StallClock()
        assertNull(c.check(1000, 990, 1000))
        assertEquals(Stall.Frozen(49_100), c.check(50_100, 990, 49_100))
        assertNull("its tick is still in the queue", c.check(51_100, 990, 1000))
        assertNull("and then it runs", c.check(52_100, 51_200, 1000))
        assertEquals("process frozen by Android for 49.1 s", MainWatch.stallText(Stall.Frozen(49_100), emptyArray()))
    }

    /** One that is really stuck after the thaw is told as before, counted from the thaw. */
    @Test fun aStallAfterTheThawIsStillTold() {
        val c = StallClock()
        c.check(1000, 990, 1000)
        c.check(50_100, 990, 49_100)
        assertNull(c.check(53_100, 990, 1000))
        assertEquals(Stall.Blocked(4000, true), c.check(54_100, 990, 1000))
        assertEquals(Stall.Blocked(10_000, false), c.check(60_100, 990, 1000))
        assertEquals(Stall.Over(11_000), c.check(62_100, 61_100, 1000))
    }

    /** A pause a little long on a busy unit is no freeze, and the watch measures its own. */
    @Test fun aSlowTickIsNoFreeze() {
        val c = StallClock()
        assertNull(c.check(3500, 990, 2500))
        assertEquals(Stall.Blocked(4010, true), c.check(5000, 990, 1500))
        val s = File("src/main/java/kg/forester/sg/RunTrail.kt").readText()
        assertTrue("clock.check(now, ackMs, now - before)" in s)
        assertFalse("a freeze is no cause of an end", "Frozen" in File("src/main/java/kg/forester/sg/Crashes.kt").readText())
    }

    /** The lamp's coming on and going out are told, what is between is not. */
    @Test fun theLogTellsWhenTheShiftLightGoesOut() {
        var now = ShiftNow()
        val said = ArrayList<String>()
        for (rpm in listOf(800, 4000, 4400, 5200, 6300, 6500, 5000, 3000, 735, 740)) {
            val next = RevLights.next(now, true, ShiftStyle.LIGHTS, rpm, 6300)
            RevLights.note(now, next, ShiftStyle.LIGHTS, rpm, 6300)?.let { said += it }
            now = next
        }
        assertEquals(listOf("shift light: on at 4400 rpm (lights, point 6300)", "shift light: out at 3000 rpm (lights, point 6300)"), said)
        val edge = RevLights.next(ShiftNow(), true, ShiftStyle.EDGES, 6400, 6300)
        assertEquals("shift light: on at 6400 rpm (edges, point 6300)", RevLights.note(ShiftNow(), edge, ShiftStyle.EDGES, 6400, 6300))
        assertTrue("lampNotes < MAX_LAMP_NOTES" in File("src/main/java/kg/forester/sg/service/EngineGuard.kt").readText())
    }
}
