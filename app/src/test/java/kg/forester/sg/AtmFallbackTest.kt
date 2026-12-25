package kg.forester.sg

import kg.forester.sg.service.EngineGuard
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AtmFallbackTest {
    @Test fun aGoodBarometerStays() = assertEquals(95f, EngineGuard.atmOf(95f, 99f, 800.0)!!, 0.01f)

    /** The highest pass around here is at about 57 kPa: a real pressure, no nonsense (60 was the lowest up to beta27). */
    @Test fun aHighPassIsReal() = assertEquals(57f, EngineGuard.atmOf(57f, 99f, 4655.0)!!, 0.01f)

    /** A41009 from cold: λ 1.70 with the injectors open and no correction is a sensor warming up, not AFR 25. */
    @Test fun aColdWidebandIsNoLeanEngine() {
        val e = kg.forester.sg.ssm.EcuSnapshot(rpm = 1400, coolantC = 24, injPwMs = 4.2f, afCorrPct = 0f, lambda = 1.7f)
        assertEquals(true, EngineGuard.sensorCold(e))
        assertEquals("coasting: the injectors shut", false, EngineGuard.sensorCold(e.copy(injPwMs = 0f)))
        assertEquals("warm: told as read", false, EngineGuard.sensorCold(e.copy(coolantC = 88)))
        assertEquals("closed loop", false, EngineGuard.sensorCold(e.copy(afCorrPct = 12f)))
        assertEquals("lean, and the sensor at work", false, EngineGuard.sensorCold(e.copy(lambda = 1.2f)))
    }

    @Test fun noBarometerStaysNull() = assertNull(EngineGuard.atmOf(null, 99f, 800.0))

    @Test fun nonsenseTakesTheStillManifold() = assertEquals(99f, EngineGuard.atmOf(150f, 99f, 800.0)!!, 0.01f)

    @Test fun nonsenseWithoutStillManifoldTakesGpsAltitude() {
        // about 92 kPa at 800 m
        assertEquals(92f, EngineGuard.atmOf(150f, null, 800.0)!!, 0.6f)
    }

    @Test fun nonsenseWithNothingElseIsSeaLevel() = assertEquals(101.3f, EngineGuard.atmOf(150f, null, null)!!, 0.01f)

    @Test fun boostShowsWithTheStandIn() {
        // Tribe: MAP 160 kPa under boost, barometer reading 150
        val e = EcuSnapshot(mapKpa = 160f, atmKpa = EngineGuard.atmOf(150f, 100f, null))
        assertEquals(0.6f, e.boostBar!!, 0.001f)
    }
}
