package kg.forester.sg.service

import kg.forester.sg.ssm.LockState
import kotlin.math.abs

/**
 * S-07: the torque converter's lock-up checked against its slip, for the «Коробка» screen and the «lockSlip» alert.
 *
 * It was a DANGER voice alarm at a duty over 60 % with 10 % slip for 3 s: partial lock-up (60–90 %) slips by design
 * on the 4EAT/5EAT, nothing asked for a steady speed (a kickdown or a tip-in slips the converter on purpose), and
 * the engine's rpm and the turbine's speed come from two units read apart (the TCU every few ECU rounds), so the
 * slip could be worked out of an rpm a second older than the turbine's speed. Now «не держит» takes:
 * - a full lock-up command, duty ≥ [FULL_DUTY] %;
 * - over [SLIP_PCT] % slip above [MIN_RPM] rpm;
 * - the two speeds read within [ALIGN_MS] of each other;
 * - a steady speed, under [ACCEL_KMHS] km/h a second over [ACCEL_MIN_MS]…[ACCEL_SPAN_MS];
 * - all of that for [HOLD_MS].
 * A sample with the speeds read too far apart says nothing either way; any other sample that fails resets the
 * count. The alert is a WARN (Analyzer's `lockSlipF` tells the same fault over 10 s).
 */
class LockWatch {
    private var sinceMs = 0L
    private var lastSpeed: Int? = null
    private var lastSpeedMs = 0L
    private var lastAccel: Float? = null

    data class Out(val slipPct: Float?, val lock: LockState)

    /**
     * One TCU sample at [now]: [duty] the lock-up command, [turbineRpm]; [rpm] and [speedKmh] from the engine unit's
     * latest sample, read at [rpmAtMs].
     */
    fun step(duty: Float?, turbineRpm: Int?, rpm: Int?, speedKmh: Int?, rpmAtMs: Long, now: Long): Out {
        val slip = turbineRpm?.let { tr -> if (rpm != null && rpm > 800) (rpm - tr) * 100f / rpm else null }
        // the speed's change against a reference sample at least ACCEL_MIN_MS old (km/h are whole numbers: a shorter
        // span says nothing); a TCU read sooner than that after it (a fast round) takes the last figure
        val accel = speedKmh?.let { v ->
            val prev = lastSpeed
            val dt = rpmAtMs - lastSpeedMs
            when {
                prev == null || dt < 0 || dt > ACCEL_SPAN_MS -> { lastSpeed = v; lastSpeedMs = rpmAtMs; lastAccel = null; null }
                dt >= ACCEL_MIN_MS -> ((v - prev) * 1000f / dt).also { lastSpeed = v; lastSpeedMs = rpmAtMs; lastAccel = it }
                else -> lastAccel
            }
        }
        val aligned = abs(now - rpmAtMs) < ALIGN_MS
        val slipping = (duty ?: 0f) >= FULL_DUTY && (slip ?: 0f) > SLIP_PCT && (rpm ?: 0) > MIN_RPM &&
            accel != null && abs(accel) < ACCEL_KMHS
        when {
            !aligned -> Unit
            !slipping -> sinceMs = 0L
            sinceMs == 0L -> sinceMs = now
        }
        // only a sample that itself shows it: one read apart keeps the count going but proves nothing
        val held = if (sinceMs == 0L || !aligned || !slipping) 0L else now - sinceMs
        return Out(slip, LockState.of(duty, slip, held))
    }

    fun reset() { sinceMs = 0L; lastSpeed = null; lastSpeedMs = 0L; lastAccel = null }

    companion object {
        const val FULL_DUTY = 90f
        const val SLIP_PCT = 10f
        const val MIN_RPM = 1200
        const val ALIGN_MS = 300L
        const val ACCEL_KMHS = 1.5f
        const val ACCEL_MIN_MS = 500L
        const val ACCEL_SPAN_MS = 5000L
        const val HOLD_MS = 3000L
    }
}
