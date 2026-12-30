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
 * - a steady speed, under [ACCEL_KMHS] km/h a second against the newest sample at least [ACCEL_MIN_MS] old (the
 *   review: over 0.5 s one whole-km/h tick of a steady 90.5 read 2 km/h a second and started the count over);
 * - all of that for [HOLD_MS].
 * A sample with the speeds read too far apart says nothing either way; any other sample that fails resets the
 * count. The alert is a WARN (Analyzer's `lockSlipF` tells the same fault over 10 s).
 */
class LockWatch {
    private var sinceMs = 0L
    /** The engine unit's speed samples (time, km/h) of the last [ACCEL_SPAN_MS]. */
    private val speeds = ArrayDeque<Pair<Long, Int>>()

    data class Out(val slipPct: Float?, val lock: LockState)

    /**
     * One TCU sample at [now]: [duty] the lock-up command, [turbineRpm]; [rpm] and [speedKmh] from the engine unit's
     * latest sample, read at [rpmAtMs].
     */
    fun step(duty: Float?, turbineRpm: Int?, rpm: Int?, speedKmh: Int?, rpmAtMs: Long, now: Long): Out {
        val slip = slip(rpm, turbineRpm)
        // the speed's change against the newest sample at least ACCEL_MIN_MS old: km/h are whole numbers, and one tick
        // over 2 s is 0.5 km/h a second; the same engine sample seen by several TCU reads (a fast round) counts once
        val accel = speedKmh?.let { v ->
            if (speeds.isNotEmpty() && rpmAtMs < speeds.last().first) speeds.clear()
            if (speeds.isEmpty() || rpmAtMs > speeds.last().first) speeds.addLast(rpmAtMs to v)
            while (speeds.isNotEmpty() && rpmAtMs - speeds.first().first > ACCEL_SPAN_MS) speeds.removeFirst()
            val ref = speeds.lastOrNull { rpmAtMs - it.first >= ACCEL_MIN_MS } ?: return@let null
            (speeds.last().second - ref.second) * 1000f / (speeds.last().first - ref.first)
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

    fun reset() { sinceMs = 0L; speeds.clear() }

    companion object {
        /** The converter's slip, %: null with the engine near idle, where a stall is the ordinary thing. */
        fun slip(rpm: Int?, turbineRpm: Int?): Float? =
            if (rpm != null && turbineRpm != null && rpm > 800) (rpm - turbineRpm) * 100f / rpm else null

        /**
         * The engine's revs at the moment [atMs] of a transmission's read, between the engine's samples before and after
         * it; null where these two don't surround it or are over [BETWEEN_MS] apart. A pull climbs 600–700 rpm a second:
         * the turbine read a quarter of a second after the revs made a locked converter «slip» by −3 % going up and by
         * +5 % coming down (a pull with a variator, 30.12), and at a full command it was shown as still engaging.
         */
        fun rpmAt(before: Int?, beforeMs: Long, after: Int?, afterMs: Long, atMs: Long): Int? {
            if (before == null || after == null || afterMs <= beforeMs || afterMs - beforeMs > BETWEEN_MS) return null
            if (atMs !in beforeMs..afterMs) return null
            return before + ((after - before) * (atMs - beforeMs) / (afterMs - beforeMs)).toInt()
        }

        /**
         * [t] with the slip by the engine's revs [rpm] of its own moment. «Не держит» is [step]'s to say and to take
         * back, at a steady speed, where the two ways give the same.
         */
        fun settled(t: kg.forester.sg.ssm.TcuSnapshot, rpm: Int?): kg.forester.sg.ssm.TcuSnapshot {
            val s = slip(rpm, t.turbineRpm) ?: return t
            return t.copy(slipPct = s, lock = if (t.lock == LockState.SLIPPING) t.lock else LockState.of(t.lockUpPct, s, 0L))
        }

        const val BETWEEN_MS = 2000L
        const val FULL_DUTY = 90f
        const val SLIP_PCT = 10f
        const val MIN_RPM = 1200
        const val ALIGN_MS = 300L
        const val ACCEL_KMHS = 1.5f
        const val ACCEL_MIN_MS = 2000L
        const val ACCEL_SPAN_MS = 5000L
        const val HOLD_MS = 3000L
    }
}
