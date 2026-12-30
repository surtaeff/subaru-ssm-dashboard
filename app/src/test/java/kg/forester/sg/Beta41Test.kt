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

    /** Set to 3200 the lights begin at 2080 and not 2000 below: the hint under them says the real revs. */
    @Test fun theHintSaysWhereTheLightsBegin() {
        assertEquals(2080, RevLights.from(3200))
        assertEquals(4300, RevLights.from(6300))
        for (at in listOf(2000, 3200, 6300, 9000)) {
            assertEquals(0, RevLights.next(ShiftNow(), true, ShiftStyle.LIGHTS, RevLights.from(at) - 1, at).lit)
            assertEquals(1, RevLights.next(ShiftNow(), true, ShiftStyle.LIGHTS, RevLights.from(at), at).lit)
        }
        val ui = File("src/main/java/kg/forester/sg/ui/LogSettingsScreens.kt").readText()
        assertFalse("за 2000 оборотов до порога" in ui)
        assertTrue("RevLights.from(at)} об/мин" in ui)
    }
}
