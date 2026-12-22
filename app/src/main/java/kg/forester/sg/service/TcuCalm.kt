package kg.forester.sg.service

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kotlin.math.abs

/**
 * When the running stream is worth stopping for the transmission. Each read of it stops the engine's stream for a part of a
 * second: on beta22 every 3–5 s, seen as a small freeze of every needle (Алекс, 2026-12-22). So, with nothing of the
 * transmission's on the screen, it is read when something happened to it (a shift, the car stopped or moved off), when the
 * last read was out of the ordinary, and otherwise every [MOVING_MS], [STANDING_MS] at a standstill, where the idle rules
 * want the selector (PN_HOLD_MS).
 */
class TcuCalm {
    private var lastRatio: Pair<Long, Float>? = null
    private var wasStanding: Boolean? = null
    private var eventMs = -1L

    /** Each engine sample: a leap of the revs against the speed is a shift. */
    fun sample(rpm: Int?, speedKmh: Int?, now: Long) {
        if (rpm == null || speedKmh == null) return
        val standing = speedKmh == 0
        if (wasStanding != null && wasStanding != standing) eventMs = now
        wasStanding = standing
        // at 20 km/h and up, where the whole km/h steps of the speed are small against it (as Analyzer.gears)
        val ratio = if (speedKmh >= 20 && rpm > 700) rpm / speedKmh.toFloat() else null
        val was = lastRatio
        if (ratio != null && was != null && now - was.first <= 700L && abs(ratio / was.second - 1f) >= 0.12f) eventMs = now
        lastRatio = ratio?.let { now to it }
    }

    /** [sinceMs] since the last read, which gave [last]. The caller's own shortest gap comes on top. */
    fun due(now: Long, sinceMs: Long, shown: Boolean, last: TcuSnapshot?, live: EcuSnapshot): Boolean =
        shown || (eventMs >= 0 && now - eventMs !in 0 until SETTLE_MS) || last == null || unusual(last, live) || sinceMs >= (if (wasStanding == true) STANDING_MS else MOVING_MS)

    /** The transmission has been read. */
    fun read() { eventMs = -1L }

    companion object {
        /** The transmission's values that change by the second; the gear follows the shifts, the ATF is slow. */
        val FAST = setOf("lockupPct", "slip", "transfer")
        const val MOVING_MS = 20_000L
        const val STANDING_MS = 5_000L
        /** A shift is over this long after its leap: read sooner, the unit may still give the gear before. */
        const val SETTLE_MS = 700L

        /** Something the rules watch over time: hot ATF, its lamp, a converter slipping while told to lock up. */
        fun unusual(t: TcuSnapshot, e: EcuSnapshot): Boolean =
            (t.atfC ?: 0) >= 95 || t.atfLamp == true ||
                ((t.lockUpPct ?: 0f) >= 90f && t.turbineRpm != null && e.rpm != null && e.rpm - t.turbineRpm > 40 + (e.speedKmh ?: 0) / 2)
    }
}
