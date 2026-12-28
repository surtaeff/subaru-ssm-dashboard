package kg.forester.sg

import kg.forester.sg.data.AirPower
import kg.forester.sg.data.MORE_VALUES
import kg.forester.sg.data.Pace
import kg.forester.sg.data.PollPace
import kg.forester.sg.data.PollRates
import kg.forester.sg.service.EngineGuard
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ui.ABOUT_MARK
import kg.forester.sg.ui.Metrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Power and torque by the air flow, asked for by Alexander (2026-12-28): an estimate for a card, not a measurement. */
class Beta36Test {
    private fun e(maf: Float?, rpm: Int?, inj: Float? = 8f) = EcuSnapshot(timeMs = 1, mafGs = maf, rpm = rpm, injPwMs = inj)

    @Test fun powerIsTheAirTimesTheFactor() {
        assertEquals(250f, AirPower.hp(e(200f, 5000), 1.25f)!!, 0.01f)
        assertEquals(240f, AirPower.hp(e(200f, 5000), 1.2f)!!, 0.01f)
    }

    /** 250 metric hp at 4000 rpm are 183.9 kW over 418.9 rad/s. */
    @Test fun torqueIsThePowerOverTheTurns() {
        assertEquals(439f, AirPower.nm(e(200f, 4000), 1.25f)!!, 0.5f)
        // the same air at half the turns is twice the torque
        assertEquals(878f, AirPower.nm(e(200f, 2000), 1.25f)!!, 1f)
    }

    @Test fun nothingIsMadeUp() {
        assertNull(AirPower.hp(e(null, 3000), 1.25f)); assertNull(AirPower.nm(e(null, 3000), 1.25f)); assertNull(AirPower.nm(e(50f, null), 1.25f))
        // the engine stands: no torque out of a division by next to nothing
        assertNull(AirPower.nm(e(2f, 0), 1.25f)); assertNull(AirPower.nm(e(2f, 300), 1.25f)); assertEquals(0f, AirPower.hp(e(2f, 0), 1.25f)!!, 0f)
        // a diesel breathes far more air than it burns
        assertNull(AirPower.hp(e(100f, 2000), 1.25f, diesel = true)); assertNull(AirPower.nm(e(100f, 2000), 1.25f, diesel = true))
    }

    /** Off the throttle in gear the injectors are shut: air goes through, power does not come out. */
    @Test fun noFuelNoPower() {
        assertEquals(0f, AirPower.hp(e(12f, 3000, inj = 0f), 1.25f)!!, 0f); assertEquals(0f, AirPower.nm(e(12f, 3000, inj = 0f), 1.25f)!!, 0f)
        // an ECU that gives no injector time is not taken for a shut one
        assertEquals(15f, AirPower.hp(e(12f, 3000, inj = null), 1.25f)!!, 0.01f)
    }

    @Test fun theFactorStaysSensible() {
        assertEquals(1.25f, AirPower.FACTOR, 0f)
        assertEquals(1f, AirPower.sane(0.2f), 0f); assertEquals(1.5f, AirPower.sane(9f), 0f); assertEquals(1.22f, AirPower.sane(1.22f), 0f); assertEquals(1.25f, AirPower.sane(Float.NaN), 0f)
    }

    @Test fun bothAreCardsOfTheCatalogue() {
        for (id in listOf("airHp", "airNm")) {
            val i = Metrics.of(id, emptyList()); assertNotNull(id, i)
            // near, not exact: the name says so wherever it stands
            assertEquals(ABOUT_MARK, i!!.mark); assertTrue(id, id in MORE_VALUES); assertTrue(id, id in EngineGuard.RANGE_KEYS)
            // made of the air and the turns, which every request brings: nothing to choose
            assertEquals(Pace.EVERY, PollPace.of(id, PollPace.Plan(emptyMap(), emptyMap()))); assertTrue(PollRates.offered(id).isEmpty())
        }
        assertEquals("л.с.", Metrics.of("airHp", emptyList())!!.unit); assertEquals("Н·м", Metrics.of("airNm", emptyList())!!.unit)
    }
}
