package kg.forester.sg.service

import kg.forester.sg.data.Mono
import kg.forester.sg.ssm.EcuSnapshot
import kg.forester.sg.ssm.TcuSnapshot
import kotlin.math.abs
import kotlin.math.ln

/**
 * How long a reading of the transmission stands for. In the engine's stream it is read every 5 to 45 s on purpose
 * ([TcuCalm]), and up to 1.0-beta27 the lock-up, the slip, the transfer clutch and the gear of that moment stood on the
 * screens and in every row of the log until the next one. The oil's temperature is slow and stays.
 *
 * The age is taken against the engine's sample (both stamped by the wall clock), not against now: when the link is gone
 * the whole screen is dimmed as it is ([kg.forester.sg.data.SampleAge]).
 */
object TcuAge {
    /** What changes by the second is of now for this long. */
    const val SHOWN_MS = 3_000L

    /** The most it may stand while a card has it read faster ([holdMs]). */
    const val HOLD_MAX_MS = 10_000L

    /** The gear is taken for the same up to this long after its read, see [gear]; the logs say nothing about longer. */
    const val SAME_MS = 60_000L

    /** How far the ratio may move with the gear the same (ln). */
    private const val SAME_RATIO = 0.09f

    /** Under this speed the car counts as standing (km/h), as [Gears.estimate] has it. */
    private const val STANDING = 6

    /**
     * How long a reading may stand: two of the usual gaps while something on the screen has it read often ([shown]), so that
     * one lost answer is no hole. A read that is rare all the same (an ECU whose stream must not be stopped) gets no more.
     */
    fun holdMs(shown: Boolean, usualGapMs: Long): Long =
        if (shown && usualGapMs in 1..HOLD_MAX_MS) (2 * usualGapMs).coerceIn(SHOWN_MS, HOLD_MAX_MS) else SHOWN_MS

    /** How old [t] is beside the engine's sample [e]; a reading newer than it is 0, a clock set back in between is no age. */
    private fun age(t: TcuSnapshot, e: EcuSnapshot): Long =
        (e.timeMs - t.timeMs).let { if (it in -30_000L..0L) 0L else if (it < 0) Long.MAX_VALUE else it }

    /** [t] while its lock-up, slip, transfer clutch, pressure, turbine and wheels are of now, else null: a dash. */
    fun fast(t: TcuSnapshot?, e: EcuSnapshot): TcuSnapshot? = t?.takeIf { age(it, e) <= it.holdMs }

    /** The same for a row of the log, whatever is on the screen: only a row whose own read is that fresh. */
    fun logged(t: TcuSnapshot?, e: EcuSnapshot): TcuSnapshot? = t?.takeIf { age(it, e) <= SHOWN_MS }

    /** rpm per km/h, 0 for a standing car, null when it can't be told. */
    fun ratio(e: EcuSnapshot): Float? {
        val kmh = e.speedKmh ?: return null
        if (kmh < STANDING) return 0f
        return e.rpm?.takeIf { it >= 700 }?.let { it / kmh.toFloat() }
    }

    /**
     * The gear that can be said now, null when only the last one read is known (drawn dimmed, see [gearOld]):
     * - the one just read;
     * - the one read while the revs per km/h are what they were then, or the car stood then and stands now;
     * - 4th by the ratio on a four-speed automatic. No other gear is told so: the converter slips, and that reads as a
     *   lower gear.
     *
     * By the journals of Z259PJUQ, V88XSF67, UPS9HPYF and BK7Y68V2 (150 pairs of reads 3–60 s apart): the gear said here was
     * the unit's own in 74 cases of 75, the last one read was still right in 37 of the other 75. The ratio alone named a
     * wrong gear in 35 of the 96 moving reads where it named one, 4th never (34 of 34).
     */
    fun gear(t: TcuSnapshot?, e: EcuSnapshot): Int? {
        val g = t?.gear?.takeIf { it > 0 } ?: return null
        if (age(t, e) <= SHOWN_MS || (age(t, e) <= SAME_MS && same(t.ratio, ratio(e)))) return g
        return Gears.fourth(e.rpm, e.speedKmh)
    }

    private fun same(then: Float?, now: Float?): Boolean = when {
        then == null || now == null -> false
        then == 0f || now == 0f -> then == now
        else -> abs(ln(now / then)) < SAME_RATIO
    }

    /** The gear shown is the last one the unit gave, and a shift since then is possible. */
    fun gearOld(t: TcuSnapshot?, e: EcuSnapshot): Boolean = (t?.gear ?: 0) > 0 && gear(t, e) == null

    /** The gear to show: what can be said now, else the last one read ([gearOld]). */
    fun gearShown(t: TcuSnapshot?, e: EcuSnapshot): Int? = gear(t, e) ?: t?.gear

    /** The usual gap between the reads: the shorter of the last two, so that a lost one doesn't make the pace look slow. */
    class Pace {
        private var last = 0L
        private var gap = Long.MAX_VALUE

        /** A read at [now] ([Mono]); how long it may stand ([holdMs]). */
        fun read(now: Long, shown: Boolean): Long {
            val g = if (last == 0L || now <= last) Long.MAX_VALUE else now - last
            val usual = minOf(g, gap)
            last = now
            gap = g
            return holdMs(shown, usual)
        }
    }

    /**
     * The transmission's values drawn on a page of the colour screen, which is no composition (ui.ScreenRenderer): it is
     * read for them as for a card (see WantsTcu), else they would mostly be a dash there.
     */
    object Outside {
        @Volatile private var fastMs = Long.MIN_VALUE / 2
        @Volatile private var gearMs = Long.MIN_VALUE / 2

        fun drawn(id: String, now: Long = Mono.ms()) {
            if (id in TcuCalm.FAST) fastMs = now else if (id in TcuCalm.GEAR) gearMs = now
        }

        fun fast(now: Long = Mono.ms()) = now - fastMs in 0..SEEN_MS
        fun gear(now: Long = Mono.ms()) = now - gearMs in 0..SEEN_MS

        /** A page is drawn several times a second. */
        private const val SEEN_MS = 3_000L
    }
}
