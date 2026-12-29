package kg.forester.sg

import kg.forester.sg.data.RevLights
import kg.forester.sg.data.Settings
import kg.forester.sg.data.ShiftNow
import kg.forester.sg.data.ShiftStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shift light: the flashing edges as they were, or lights that run from the sides to the centre as the revs climb. */
class RevLightsTest {
    private fun lights(rpm: Int, at: Int = 6300, was: ShiftNow = ShiftNow()) = RevLights.next(was, true, ShiftStyle.LIGHTS, rpm, at)

    @Test fun theLightsStartTwoThousandBelowTheShiftPoint() {
        assertEquals(0, lights(4299).lit)
        assertEquals(1, lights(4300).lit)
    }

    /** One pair after another, all of them before the shift point, so the last ones are seen as lights and not as the flash. */
    @Test fun everyPairHasItsOwnRevsBelowTheShiftPoint() {
        val seen = (4300 until 6300 step 10).map { lights(it) }
        assertEquals((1..RevLights.PAIRS).toList(), seen.map { it.lit }.distinct())
        assertTrue(seen.none { it.over })
    }

    @Test fun atTheShiftPointAllOfThemFlash() {
        assertEquals(ShiftNow(RevLights.PAIRS, true), lights(6300))
        assertEquals(ShiftNow(RevLights.PAIRS, true), lights(7200))
    }

    /** Set low, for economy, the lights must not burn at idle. */
    @Test fun aLowShiftPointKeepsIdleDark() {
        assertEquals(0, lights(1200, at = 2000).lit)
        assertTrue(lights(1900, at = 2000).lit > 0)
    }

    /** Held steady at a pair's own revs, the needle's tremble doesn't make it flicker. */
    @Test fun aTremblingNeedleDoesNotFlickerALight() {
        val on = lights(4300)
        assertEquals(1, on.lit)
        assertEquals(1, lights(4270, was = on).lit)
        assertEquals(0, lights(4200, was = on).lit)
        assertEquals(0, lights(4270).lit)
    }

    /** The flash too, but it is let go sooner than a light goes out. */
    @Test fun theFlashHoldsOverATremble() {
        val over = lights(6300)
        assertTrue(lights(6270, was = over).over)
        assertFalse(lights(6200, was = over).over)
    }

    @Test fun theEdgesFlashAsBeforeAndHaveNoLights() {
        fun edges(rpm: Int, was: ShiftNow = ShiftNow()) = RevLights.next(was, true, ShiftStyle.EDGES, rpm, 6300)
        assertEquals(ShiftNow(), edges(6299))
        assertEquals(ShiftNow(0, true), edges(6300))
    }

    @Test fun switchedOffThereIsNothing() {
        for (s in ShiftStyle.entries) assertEquals(ShiftNow(), RevLights.next(ShiftNow(RevLights.PAIRS, true), false, s, 7000, 6300))
    }

    /** Green at the sides, then yellow, red in the middle: the last pair is red, the first is green, never back again. */
    @Test fun theColourGoesFromGreenToRed() {
        val z = (0 until RevLights.PAIRS).map { RevLights.zone(it) }
        assertEquals(listOf(0, 1, 2), z.distinct())
        assertEquals(z.sorted(), z)
    }

    @Test fun theStyleIsKeptAndTheEdgesAreTheOldOne() {
        val prefs = MapPrefs()
        assertEquals(ShiftStyle.EDGES, Settings.over(prefs).shiftStyle)
        Settings.over(prefs).shiftStyle = ShiftStyle.LIGHTS
        assertEquals(ShiftStyle.LIGHTS, Settings.over(prefs).shiftStyle)
        prefs.m["shiftStyle"] = "something newer"
        assertEquals(ShiftStyle.EDGES, Settings.over(prefs).shiftStyle)
    }
}
