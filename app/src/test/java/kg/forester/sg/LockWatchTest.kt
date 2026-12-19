package kg.forester.sg

import kg.forester.sg.service.LockWatch
import kg.forester.sg.ssm.LockState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** S-07: «не держит» (and the lockSlip alert) only at full lock-up, a steady speed and the two speeds read together. */
class LockWatchTest {
    /**
     * TCU samples every [everyMs] for [forMs]: engine 2500 rpm, turbine at [slipPct] % below, the ECU's sample read
     * [lagMs] before the TCU's, the speed going up by [accel] km/h a second from 90.
     */
    private fun run(duty: Float, slipPct: Float, forMs: Long, everyMs: Long = 1000L, lagMs: Long = 120L, accel: Float = 0f): List<LockState> {
        val w = LockWatch()
        val out = ArrayList<LockState>()
        var t = 10_000L
        val end = t + forMs
        while (t <= end) {
            val rpm = 2500
            val speed = (90 + accel * (t - 10_000L) / 1000f).toInt()
            out += w.step(duty, (rpm * (1 - slipPct / 100f)).toInt(), rpm, speed, t - lagMs, t).lock
            t += everyMs
        }
        return out
    }

    @Test fun partialLockUpSlipsByDesign() {
        val s = run(70f, 12f, 6000)
        assertTrue(s.toString(), LockState.SLIPPING !in s)
        assertEquals(LockState.ENGAGING, s.last())
    }

    @Test fun fullLockUpSlippingAtASteadySpeedFor3s() {
        // (the speed is judged over 2 s since the review: the 3 s count starts 2 s in)
        val s = run(95f, 12f, 5000)
        assertNotEquals(LockState.SLIPPING, s[1])
        assertEquals(LockState.SLIPPING, s.last())
    }

    @Test fun notWhileAccelerating() {
        val s = run(95f, 12f, 6000, accel = 3f)
        assertTrue(s.toString(), LockState.SLIPPING !in s)
    }

    @Test fun notFromAnRpmReadLongBeforeTheTurbine() {
        // the TCU read 1 s after the ECU's sample (stream mode, a slow round)
        val s = run(95f, 12f, 6000, lagMs = 1000L)
        assertTrue(s.toString(), LockState.SLIPPING !in s)
        // 250 ms apart is close enough
        assertEquals(LockState.SLIPPING, run(95f, 12f, 5000, lagMs = 250L).last())
    }

    @Test fun aFastTcuRoundStillTellsASteadySpeed() {
        // the TCU read every 250 ms (tcuEvery 1 on a fast cable): the speed is judged over 2 s or more
        assertEquals(LockState.SLIPPING, run(95f, 12f, 5000, everyMs = 250L).last())
        assertTrue(LockState.SLIPPING !in run(95f, 12f, 6000, everyMs = 250L, accel = 3f))
    }

    @Test fun aSampleReadApartKeepsTheCountButProvesNothing() {
        val w = LockWatch()
        fun step(t: Long, lag: Long, speed: Int = 90) = w.step(95f, 2200, 2500, speed, t - lag, t).lock
        step(10_000, 100)
        step(12_000, 100) // the first count: a steady speed over 2 s
        // read apart: no verdict of its own
        assertNotEquals(LockState.SLIPPING, step(14_500, 900))
        // the next one together: the 3 s since the first count
        assertEquals(LockState.SLIPPING, step(15_000, 100))
    }

    @Test fun theAlertIsAWarnNow() {
        val svc = File("src/main/java/kg/forester/sg/service/EcuService.kt").readText()
        val raise = svc.substringAfter("\"lockSlip\", ").substringBefore("30 * 60_000L")
        assertTrue(raise, raise.contains("Alerts.Level.WARN"))
        assertTrue(svc.contains("lockWatch.step(t.lockUpPct, t.turbineRpm, live.rpm, live.speedKmh, live.timeMs, now)"))
    }
}
