package kg.forester.sg

import kg.forester.sg.service.UsbAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbAskTest {
    private val a = "/dev/bus/usb/001/002"
    private val b = "/dev/bus/usb/001/003"

    @Test fun theSystemGoesFirst() {
        val u = UsbAsk()
        assertFalse(u.due(a, 1_000, true))
        assertFalse(u.due(a, 6_900, true))
        assertTrue(u.due(a, 7_000, true))
    }

    @Test fun longerWhileSomethingElseIsInFront() {
        val u = UsbAsk()
        assertFalse(u.due(a, 0, false))
        assertFalse(u.due(a, 19_000, false))
        assertTrue(u.due(a, 20_000, false))
    }

    @Test fun aKeptChoiceNeedsNoWindow() {
        val u = UsbAsk()
        assertFalse(u.due(a, 0, true))
        assertEquals("access came by itself in 2 s", u.granted(a, 2_000))
        assertNull("told once", u.granted(a, 4_000))
    }

    @Test fun notEveryThreeSeconds() {
        val u = UsbAsk()
        var asked = 0
        for (t in 0..3_600_000L step 3_000) if (u.due(a, t, true)) asked++
        assertEquals(UsbAsk.MAX, asked)
        assertEquals("access given in 3600 s, asked 3x", u.granted(a, 3_600_000))
    }

    @Test fun pluggedInAgainAsksAgain() {
        val u = UsbAsk()
        u.due(a, 0, true)
        assertTrue(u.due(a, 6_000, true))
        u.present(setOf(b))
        u.present(setOf(a))
        assertFalse("waits for the system again", u.due(a, 20_000, true))
        assertTrue(u.due(a, 26_000, true))
    }

    @Test fun oneWindowAtATime() {
        val u = UsbAsk()
        u.due(a, 0, true); u.due(b, 0, true)
        assertTrue(u.due(a, 6_000, true))
        assertFalse(u.due(b, 6_000, true))
        assertTrue(u.due(b, 11_000, true))
    }

    @Test fun byHandAtOnce() {
        val u = UsbAsk()
        u.due(a, 100_000, true)
        assertTrue(u.due(a, 106_000, true))
        assertFalse(u.due(a, 107_000, true))
        u.again()
        assertTrue(u.due(a, 107_500, false))
        assertFalse(u.due(a, 110_000, true))
    }
}
