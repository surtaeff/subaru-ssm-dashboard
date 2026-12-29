package kg.forester.sg

import kg.forester.sg.data.CarKind
import kg.forester.sg.data.Settings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tank's size, the level and the injectors the settings start from: nobody's figure is changed, nobody's guess is kept for one. */
class TankSettingsTest {
    private val prefs = MapPrefs()

    @After fun back() { CarKind.other.value = false }

    @Test fun aSubaruHasItsSixtyLitres() {
        assertEquals(60.0, Settings.over(prefs).tankL, 0.0)
    }

    @Test fun anotherMakeHasNoTankUntilItIsEntered() {
        val s = Settings.over(prefs)
        CarKind.other.value = true
        assertEquals(0.0, s.tankL, 0.0)
        assertFalse(s.tankEntered)
        s.tankL = 45.0
        assertEquals(45.0, s.tankL, 0.0)
        assertTrue(s.tankEntered)
    }

    @Test fun anEnteredTankStays() {
        prefs.m["tank"] = 60f // the form saved as it was: confirmed
        val s = Settings.over(prefs)
        CarKind.other.value = true
        assertEquals(60.0, s.tankL, 0.0)
        assertFalse(s.levelGuessed)
    }

    /** A «full tank» on a car nobody gave a tank was 60 l: no level, and the real tank once it is entered. */
    @Test fun aFullTankOfTheDefaultSizeIsTheTankEnteredLater() {
        prefs.m["fuelAtRefill"] = 60f; prefs.m["fuelKnown"] = true; prefs.m["hadFull"] = true; prefs.m["usedSinceRefill"] = 12f
        val s = Settings.over(prefs)
        assertFalse("a Subaru's is right", s.levelGuessed)
        CarKind.other.value = true
        assertTrue(s.levelGuessed)
        s.tankL = 45.0
        assertFalse(s.levelGuessed)
        assertEquals(45.0, s.fuelAtRefillL, 0.0)
        assertEquals(12.0, s.usedSinceRefillL, 0.0)
    }

    /** 60 «full», 30 burnt, 20 poured in: 50 was shown as «≈ 50 л» in a tank of 45, which held about 35. */
    @Test fun aPartRefillOnTheDefaultTankIsNoLevelEither() {
        prefs.m["fuelAtRefill"] = 50f; prefs.m["fuelKnown"] = true; prefs.m["hadFull"] = true
        CarKind.other.value = true
        val s = Settings.over(prefs)
        assertTrue(s.levelGuessed)
        s.tankL = 45.0
        assertFalse(s.levelGuessed)
        assertEquals("as much under a full tank as it was", 35.0, s.fuelAtRefillL, 0.01)
    }

    @Test fun aLevelTheDriverGaveIsNoGuess() {
        prefs.m["fuelAtRefill"] = 50f; prefs.m["fuelKnown"] = true; prefs.m["hadFull"] = true
        CarKind.other.value = true
        val s = Settings.over(prefs)
        s.levelEntered(20.0)
        assertFalse(s.levelGuessed)
        assertEquals(20.0, s.fuelAtRefillL, 0.0)
        assertFalse("nor after a restart", Settings.over(prefs).levelGuessed)
    }

    /** The refills older than the driver's figure must not move it (see RefillBook), so its time is kept with it. */
    @Test fun theDriversLevelKeepsItsTime() {
        val s = Settings.over(prefs)
        assertEquals(0L, s.fuelLevelMs)
        assertEquals(0L, s.lpgLevelMs)
        s.fuelOverL = 5.0; s.lpgOverL = 6.0; s.lpgUsedSinceRefillL = 7.0
        val from = System.currentTimeMillis()
        s.levelEntered(20.0)
        s.lpgLevelEntered(30.0)
        assertTrue(s.fuelLevelMs in from..System.currentTimeMillis())
        assertTrue(s.lpgLevelMs in from..System.currentTimeMillis())
        assertEquals(30.0, s.lpgAtRefillL, 0.0)
        assertEquals(0.0, s.lpgUsedSinceRefillL, 0.0)
        assertEquals(0.0, s.fuelOverL, 0.0)
        assertEquals(0.0, s.lpgOverL, 0.0)
    }

    @Test fun aFullTankOfUnknownSizeWaitsForTheSize() {
        CarKind.other.value = true
        val s = Settings.over(prefs)
        assertFalse(s.levelGuessed)
        s.fullOfDefaultTank()
        assertTrue(s.levelGuessed)
        s.usedSinceRefillL = 7.0
        s.tankL = 45.0
        assertEquals(45.0, s.fuelAtRefillL, 0.0)
        assertEquals(7.0, s.usedSinceRefillL, 0.01)
    }

    // ---- the level counted from an empty tank (up to 1.0-beta27)

    @Test fun aLevelCountedFromNothingGoesBackToUnknownOnce() {
        prefs.m["fuelAtRefill"] = 20f; prefs.m["fuelKnown"] = false
        assertEquals(-1.0, Settings.over(prefs).fuelAtRefillL, 0.0)
        // only once: what is set later is kept whatever the mark says
        prefs.m["fuelAtRefill"] = 33f
        assertEquals(33.0, Settings.over(prefs).fuelAtRefillL, 0.0)
    }

    // ---- the stock injectors of a car without a MAF and a turbo (260 cc/min up to 1.0-beta27, measured 360)

    @Test fun aNewCarCountsByTheMeasuredInjectors() {
        assertEquals(360, Settings.over(prefs).naInjectorCc)
    }

    /** The litres are flow × k: a calibrated k stays with the flow it was learned on, and the consumption doesn't jump. */
    @Test fun aCalibratedCarKeepsItsConsumption() {
        prefs.m["fuelK"] = 1.385f
        val s = Settings.over(prefs)
        assertEquals(260 * 1.385, s.naInjectorCc * s.fuelK, 0.01)
        // the next calibration is on the same flow
        s.fuelK = 1.41
        assertEquals(260, s.naInjectorCc)
        // the driver starts over
        s.fuelK = 1.0
        assertEquals(360, s.naInjectorCc)
        s.fuelK = 1.05
        assertEquals("settled for good", 360, s.naInjectorCc)
    }

    /** Half a tank counted one way and half the other would teach a wrong k at the next full refill. */
    @Test fun aCountUnderWayIsFinishedTheOldWay() {
        prefs.m["hadFull"] = true; prefs.m["usedSinceFull"] = 14f
        assertEquals(260, Settings.over(prefs).naInjectorCc)
        // without a full refill behind there is nothing to calibrate against
        val never = MapPrefs().apply { m["usedSinceFull"] = 14f }
        assertEquals(360, Settings.over(never).naInjectorCc)
    }

    @Test fun aKnownLevelStays() {
        prefs.m["fuelAtRefill"] = 35f; prefs.m["fuelKnown"] = true
        assertEquals(35.0, Settings.over(prefs).fuelAtRefillL, 0.0)
        // a full tank from before the mark existed (0.9): a real level, marked now
        val old = MapPrefs().apply { m["fuelAtRefill"] = 60f; m["hadFull"] = true }
        assertEquals(60.0, Settings.over(old).fuelAtRefillL, 0.0)
        assertTrue(Settings.over(old).fuelLevelKnown)
    }
}
