package kg.forester.sg

import kg.forester.sg.service.SensorWake
import kg.forester.sg.ssm.EcuSnapshot
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The A/F byte at λ 1.70 from an engine start until the sensor gives its first real number, whatever the coolant. */
class SensorWakeTest {
    private val w = SensorWake()

    /** Q5255HMQ, 2026-12-25 20:05: restarted at 81 °C, 1.70 at first, 0.87 twelve seconds later. */
    @Test fun aWarmRestartWaitsForTheFirstRealNumber() {
        assertFalse("the engine stands", w.asleep(1.695f, 0, 0))
        assertTrue(w.asleep(1.695f, 1078, 1_000))
        assertTrue("coasting off while it still sleeps", w.asleep(1.695f, 1900, 8_000))
        assertFalse(w.asleep(0.87f, 1304, 12_000))
    }

    /** Single 1.70 between 0.95 and 0.93 while driving (Z259PJUQ): air after a fuel cut, a real reading. */
    @Test fun airAfterAFuelCutStays() {
        w.asleep(0.95f, 2000, 0)
        assertFalse(w.asleep(1.695f, 1100, 5_000))
        assertFalse(w.asleep(0.93f, 1100, 10_000))
        assertFalse(w.asleep(1.695f, 1500, 15_000))
    }

    @Test fun aTouchOfTheGasOnAColdEngineIsNoColdSensor() {
        fun e(lambda: Float, corr: Float, rpm: Int, cool: Int = 69) = EcuSnapshot(lambda = lambda, afCorrPct = corr, rpm = rpm, coolantC = cool, injPwMs = 1.8f)
        assertTrue("not a real number yet", w.waits(e(1.695f, 0f, 1100, 40), 0, false))
        assertFalse(w.waits(e(0.98f, -1.6f, 773), 60_000, false))
        // the video of Z259PJUQ: 2058 rpm let go of, the fuel is cut, the correction at 0, the injectors' byte an old one
        assertFalse("air after the cut", w.waits(e(1.695f, 0f, 1160), 61_000, false))
        assertFalse(w.waits(e(1.695f, 0.8f, 1023), 61_700, false))
        assertFalse(w.waits(e(1.07f, 1.6f, 843), 63_000, false))
        assertFalse("the engine stands", w.waits(e(1.695f, 0f, 0), 70_000, false))
        assertTrue("started again: it is asked anew", w.waits(e(1.695f, 0f, 1200), 80_000, false))
    }

    @Test fun aSensorColdForLongerIsStillWaitedForOnAColdEngine() {
        val e = EcuSnapshot(lambda = 1.695f, afCorrPct = 0f, rpm = 1100, coolantC = 35, injPwMs = 2.5f)
        for (s in 0..400 step 10) assertTrue("$s s", w.waits(e, s * 1000L, false))
        assertFalse("a diesel idles this lean", SensorWake().waits(e.copy(coolantC = 85), 0, true))
    }

    @Test fun aStopPutsItBackToSleep() {
        w.asleep(0.95f, 800, 0)
        w.asleep(1.695f, 0, 10_000)
        assertTrue(w.asleep(1.695f, 900, 20_000))
    }

    /** The app away for minutes may have missed a stop; a sensor at work shows itself with the first number. */
    @Test fun aLongSilenceMayHideARestart() {
        w.asleep(0.95f, 800, 0)
        assertFalse("a short hole is no restart", w.asleep(1.695f, 800, 30_000))
        assertTrue(w.asleep(1.695f, 800, 30_000 + SensorWake.AWAY_MS + 1))
        assertFalse(w.asleep(0.96f, 800, 30_000 + SensorWake.AWAY_MS + 500))
    }

    /** The longest wait in the logs is 166 s. Past five minutes it is no warming up: the number is told as read. */
    @Test fun aDeadSensorIsNotCalledWarmingForever() {
        for (s in 0..299 step 10) assertTrue("$s s", w.asleep(1.695f, 800, s * 1000L))
        assertFalse(w.asleep(1.695f, 800, SensorWake.WARMING_MS))
    }

    @Test fun nothingReadIsNothingToHide() {
        assertFalse(w.asleep(null, 900, 0))
        assertTrue("the rpm left out of one sample", w.asleep(1.695f, null, 1_000))
        assertFalse("no rpm at all yet", SensorWake().asleep(1.695f, null, 0))
    }
}
