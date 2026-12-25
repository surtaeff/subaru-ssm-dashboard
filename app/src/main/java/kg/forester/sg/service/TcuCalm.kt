package kg.forester.sg.service

import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kotlin.math.abs

/**
 * When the running stream is worth stopping for the transmission. Each read of it stops the engine's stream for a part of a
 * second: on beta22 every 3–5 s, seen as a small freeze of every needle (Алекс, 2026-12-22). So, with nothing of the
 * transmission's on the screen, it is read when something happened to it (a shift, the car stopped or moved off), when the
 * last read was out of the ordinary, and otherwise every [GAP_MS] ([GAP_MOVING_MS] on the move). At a standstill the idle rules want the selector
 * (PN_HOLD_MS): P to D loads the converter, and the leap of the manifold pressure is the event that has it read. Every
 * 5 s there, as in beta23, was still a hole of 1 s in each 5.4 (4QGQ9K3N, 2026-12-23).
 *
 * In town the shifts and the stop-and-go come every few seconds, and beta24 still stopped the stream for each (the same
 * unit on 2026-12-23: 19:36:52, :57, 19:37:13, :16, :20, :24). So what happened is read at most every [EVENT_GAP_MS], the
 * last of it when that is over; only with the gear itself on the screen every [EVENT_GAP_SHOWN_MS].
 */
class TcuCalm {
    private var lastRatio: Pair<Long, Float>? = null
    private var wasStanding: Boolean? = null
    private var eventMs = -1L
    /** The idle's manifold pressure of the last seconds, and the time of its last sample; null when moving. */
    private var idleMap: Pair<Long, Float>? = null
    private var leapMs = Long.MIN_VALUE / 2

    /** Each engine sample: a leap of the revs against the speed is a shift. */
    fun sample(rpm: Int?, speedKmh: Int?, now: Long, mapKpa: Float? = null) {
        if (rpm == null || speedKmh == null) return
        val standing = speedKmh == 0
        if (wasStanding != null && wasStanding != standing) eventMs = now
        wasStanding = standing
        val base = idleMap
        idleMap = when {
            !standing || mapKpa == null -> null
            base == null || now - base.first !in 0L..2000L -> now to mapKpa
            abs(mapKpa - base.second) >= SELECTOR_KPA -> {
                // the compressor and a blip of the throttle leap as well: one read each at most, [LEAP_GAP_MS] apart
                if (now - leapMs >= LEAP_GAP_MS) { eventMs = now; leapMs = now }
                now to mapKpa
            }
            else -> now to base.second + (mapKpa - base.second) * ((now - base.first) / 3000f).coerceIn(0f, 1f)
        }
        // at 20 km/h and up, where the whole km/h steps of the speed are small against it (as Analyzer.gears)
        val ratio = if (speedKmh >= 20 && rpm > 700) rpm / speedKmh.toFloat() else null
        val was = lastRatio
        if (ratio != null && was != null && now - was.first <= 700L && abs(ratio / was.second - 1f) >= 0.12f) eventMs = now
        lastRatio = ratio?.let { now to it }
    }

    /** [sinceMs] since the last read, which gave [last]. The caller's own shortest gap comes on top. */
    fun due(now: Long, sinceMs: Long, shown: Boolean, last: TcuSnapshot?, live: EcuSnapshot, gearShown: Boolean = false): Boolean =
        shown || (eventMs >= 0 && now - eventMs !in 0 until SETTLE_MS && sinceMs >= if (gearShown) EVENT_GAP_SHOWN_MS else EVENT_GAP_MS) ||
            last == null || (unusual(last, live) && sinceMs >= UNUSUAL_GAP_MS) ||
            sinceMs >= if ((live.speedKmh ?: 0) > 0) GAP_MOVING_MS else GAP_MS

    /** The oil's last two readings, with their times, and its lamp. */
    private var atf: Pair<Long, Int>? = null
    private var atfBefore: Pair<Long, Int>? = null
    private var lamp = false
    private var lampNew = false

    /** The transmission has been asked at [now] and gave [got]; null: no answer. */
    fun read(now: Long = 0L, got: TcuSnapshot? = null) {
        eventMs = -1L
        if (got == null) return
        lampNew = got.atfLamp == true && !lamp
        lamp = got.atfLamp == true
        val c = got.atfC ?: return
        atfBefore = atf
        atf = now to c
    }

    /** How soon the oil wants the next look whatever the stream loses by it; null: no sooner than usual ([StreamCare.atfGapMs]). */
    fun atfGapMs(): Long? {
        val last = atf ?: return null
        val before = atfBefore
        return StreamCare.atfGapMs(last.second, before?.second, if (before != null) last.first - before.first else 0L, lampNew)
    }

    /** The oil rose by a degree a minute and more between the last two readings, or there is only one to go by. */
    fun climbing(): Boolean {
        val last = atf ?: return true
        val before = atfBefore ?: return true
        return (last.second - before.second) * 60_000L >= last.first - before.first
    }

    companion object {
        /** The transmission's values that change by the second; the gear follows the shifts, the ATF is slow. */
        val FAST = setOf("lockupPct", "slip", "transfer")
        const val GAP_MS = 20_000L
        /** On a steady road nothing waits for the selector, and the oil is slow. */
        const val GAP_MOVING_MS = 45_000L
        /** The gear on a card, the bottom line or the selector: it follows the shifts, which are read more often for it. */
        val GEAR = setOf("gear", "gearsel")
        const val EVENT_GAP_MS = 15_000L
        const val EVENT_GAP_SHOWN_MS = 8_000L
        /** Hot oil and a slipping converter are watched over many seconds: five are often enough for that. */
        const val UNUSUAL_GAP_MS = 5_000L
        /** A warm idle goes from 31–37 kPa in P to 45–47 in D (4EAT logs): half of that is a hand on the selector. */
        const val SELECTOR_KPA = 5f
        const val LEAP_GAP_MS = 10_000L
        /** A shift is over this long after its leap: read sooner, the unit may still give the gear before. */
        const val SETTLE_MS = 700L

        /** Something the rules watch over time: hot ATF, its lamp, a converter slipping while told to lock up. */
        fun unusual(t: TcuSnapshot, e: EcuSnapshot): Boolean =
            (t.atfC ?: 0) >= 95 || t.atfLamp == true ||
                ((t.lockUpPct ?: 0f) >= 90f && t.turbineRpm != null && e.rpm != null && e.rpm - t.turbineRpm > 40 + (e.speedKmh ?: 0) / 2)
    }
}

/** How many whole minutes ago a reading was taken, by the wall clock; null while it is fresh or a moved clock makes no sense of it. */
internal fun readAgoMin(readMs: Long, wall: Long): Int? = ((wall - readMs) / 60_000L).takeIf { readMs > 0 && it in 1L..720L }?.toInt()
