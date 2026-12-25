package kg.forester.sg

import kg.forester.sg.service.BatteryMonitor
import kg.forester.sg.service.BatteryMonitor.AltLow
import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryChargeTest {
    private fun verdict(avg: Float, rev: Float? = null, seen: Boolean = false, start: Boolean = true, min: Float = 10f, flat: Boolean = false, uncharged: Float = 0f) =
        BatteryMonitor.altLow(avg, rev, seen, start, min, flat, uncharged)

    @Test fun smartChargingAtIdleIsNoFault() {
        // warm idle, fans and lights on: 12.5-13 V, even with no 13.6 V seen since the start
        assertEquals(AltLow.NONE, verdict(12.5f))
        assertEquals(AltLow.NONE, verdict(12.9f))
        assertEquals(AltLow.NONE, verdict(12.3f))
    }

    @Test fun batteryCarryingTheCarAtIdleIsNotCharging() {
        assertEquals(AltLow.DANGER, verdict(12.1f))
        assertEquals(AltLow.DANGER, verdict(11.8f, seen = true))
    }

    @Test fun aboveIdleTheRulesAreAsBefore() {
        assertEquals(AltLow.DANGER, verdict(12.3f, rev = 12.3f, seen = true))
        assertEquals(AltLow.DANGER, verdict(12.5f, rev = 12.5f))
        assertEquals(AltLow.WARN, verdict(12.9f, rev = 12.9f))
        assertEquals(AltLow.NONE, verdict(12.9f, rev = 12.9f, min = 3f))
        assertEquals(AltLow.NONE, verdict(14.1f, rev = 14.1f))
    }

    @Test fun idleSagWithGoodChargingAboveIdle() {
        // the idle part of the window low, the revved part charging: the alternator works
        assertEquals(AltLow.NONE, verdict(12.7f, rev = 13.9f))
    }

    @Test fun neverChargedCountsOnlyForAStartTheAppSaw() {
        // connected to an engine already running (head unit up late, service restarted): the 14 V right after the start was missed
        assertEquals(AltLow.NONE, verdict(12.5f, rev = 12.5f, start = false))
        assertEquals(AltLow.NONE, verdict(12.9f, rev = 12.9f, start = false))
        // but clearly below the cut-out band it is a fault either way
        assertEquals(AltLow.DANGER, verdict(12.2f, rev = 12.2f, start = false))
    }

    @Test fun cutOutHintAfterChargingWasSeen() {
        assertEquals(AltLow.CUTOUT, verdict(12.9f, rev = 12.9f, seen = true, flat = true))
        assertEquals(AltLow.CUTOUT, verdict(12.9f, seen = true, flat = true))
        assertEquals(AltLow.NONE, verdict(12.9f, rev = 12.9f, seen = true, flat = false))
    }

    /** beta28 audit, finding 5: an alternator that dies on the road sits in the cut-out's band until the battery is flat. */
    @Test fun aCutOutThatNeverEndsIsNoLongerCalledNormal() {
        // V88XSF67's real cut-out: 12.6–13.0 V, back at 14.2 V between
        assertEquals(AltLow.CUTOUT, verdict(12.8f, rev = 12.8f, seen = true, flat = true, uncharged = 5f))
        assertEquals(AltLow.UNCHARGED, verdict(12.6f, rev = 12.6f, seen = true, flat = true, uncharged = 12f))
        // the load comes and goes: not flat, and nothing was said at all before
        assertEquals(AltLow.UNCHARGED, verdict(12.6f, rev = 12.6f, seen = true, uncharged = 12f))
        // connected with the engine running, never seen charging
        assertEquals(AltLow.UNCHARGED, verdict(12.6f, rev = 12.6f, start = false, uncharged = 12f))
        // nearly flat: red as before, however short
        assertEquals(AltLow.DANGER, verdict(12.3f, rev = 12.3f, seen = true, uncharged = 1f))
        assertEquals(AltLow.NONE, verdict(14.1f, rev = 14.1f, seen = true, uncharged = 0f))
        // at idle alone (a jam with everything on) it says nothing: the alternator gives 12.4–12.6 V there
        assertEquals(AltLow.NONE, verdict(12.5f, seen = true, uncharged = 30f))
    }

    /** A straight line through the voltage: «около 34 %» was finer than it is. */
    @Test fun theChargeIsShownInTens() {
        assertEquals(30, BatteryMonitor.socAbout(BatteryMonitor.socPct(12.11f)))
        assertEquals(100, BatteryMonitor.socAbout(BatteryMonitor.socPct(12.9f)))
        assertEquals(0, BatteryMonitor.socAbout(BatteryMonitor.socPct(11.5f)))
        assertEquals(50, BatteryMonitor.socAbout(45))
    }
}
