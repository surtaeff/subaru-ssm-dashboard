package kg.forester.sg.ssm

import kotlin.math.abs

/**
 * PID 0B's scale (O-05). PID 4F tells the test equipment the most the unit's MAP reads: byte D × 10 kPa (SAE J1979,
 * «External Test Equipment Configuration Information #1»). A unit that puts more than 255 kPa there may spread
 * 0B's one byte over that range: GM's 1.4 and 1.5 turbos say D = 0x22 (340 kPa) and generic tools that read 0B at
 * 1 kPa a bit show them a vacuum with the engine stopped (diag.net, «GM 1.4L and 1.5L Turbo Impossible MAP Values in
 * Generic OBDII»: 4F support was what every wrong log had in common). The standard's own wording of the rule could
 * not be checked, so 4F alone rescales nothing: with the engine stopped and the key on, where the manifold holds the
 * atmosphere, 0B shows which scale it has against PID 33's barometer. [VOTES] readings in a row agreeing within
 * [TOL_KPA] with one scale and not the other settle it for the connection; until then (and for good where the two
 * can't be told apart, a D of 26–27) 0B is read the standard way.
 */
class ObdMapScale(
    /** PID 4F byte D × 10, kPa; null where the unit has no 4F or sends 0 there (the standard 255 kPa). */
    val maxKpa: Int?,
) {
    enum class Verdict { STANDARD, SCALED, UNKNOWN }

    /** kPa per bit if the unit spreads 0B over [maxKpa]. */
    val k: Float = (maxKpa ?: 255) / 255f

    var verdict: Verdict = if (maxKpa == null || abs(maxKpa - 255) <= 5) Verdict.STANDARD else Verdict.UNKNOWN
        private set

    private var scaledVotes = 0
    private var standardVotes = 0

    /** The manifold pressure of a 0B byte [raw], kPa, by the scale settled so far. */
    fun kpa(raw: Int): Float = if (verdict == Verdict.SCALED) raw * k else raw.toFloat()

    /**
     * One 0B reading [raw] with the engine at [rpm] and the barometer (PID 33) at [baroKpa]: a vote while the engine
     * is stopped. Returns the verdict when this reading settled it, else null.
     */
    fun see(raw: Int, baroKpa: Int?, rpm: Int?): Verdict? {
        if (verdict != Verdict.UNKNOWN || rpm != 0 || baroKpa == null || baroKpa !in 50..110) return null
        val standard = abs(raw - baroKpa).toFloat()
        val scaled = abs(raw * k - baroKpa)
        when {
            scaled <= TOL_KPA && standard > TOL_KPA -> { scaledVotes++; standardVotes = 0 }
            standard <= TOL_KPA && scaled > TOL_KPA -> { standardVotes++; scaledVotes = 0 }
            else -> { scaledVotes = 0; standardVotes = 0; return null }
        }
        verdict = when {
            scaledVotes >= VOTES -> Verdict.SCALED
            standardVotes >= VOTES -> Verdict.STANDARD
            else -> return null
        }
        return verdict
    }

    companion object {
        const val TOL_KPA = 6f
        const val VOTES = 3

        /** PID 4F's answer data (A B C D) → its MAP maximum, kPa; null for none or 0. */
        fun maxOf4F(d: ByteArray?): Int? = d?.getOrNull(3)?.toInt()?.and(0xFF)?.takeIf { it != 0 }?.let { it * 10 }
    }
}

/**
 * O-07: the throttle as an opening, 0 % shut to 100 % floored, out of OBD's absolute PID 11 (or the pedal's 49). J1979
 * scales the sensor's voltage, not the blade's travel: a drive-by-wire car reads about 15 % shut and 75–85 % floored,
 * so a «90 % = full throttle» never came. Shut is the least seen and floored the most seen, each over two readings
 * in a row (one bad frame moves neither); until the driver has floored it, floored is taken [MIN_SPAN] points above
 * shut (a cable car's 10–95 % passes it at once).
 */
class ThrottleSpan {
    private var lo = Float.NaN
    private var hi = Float.NaN
    private var prev = Float.NaN

    fun opening(v: Float?): Float? {
        if (v == null || v.isNaN() || v !in 0f..100f) return null
        if (!prev.isNaN()) {
            val low = maxOf(prev, v)
            val high = minOf(prev, v)
            lo = if (lo.isNaN()) low else minOf(lo, low)
            hi = if (hi.isNaN()) high else maxOf(hi, high)
        }
        prev = v
        if (lo.isNaN()) return null
        val shut = minOf(lo, MAX_SHUT)
        val span = maxOf(hi - shut, MIN_SPAN)
        return ((v - shut) / span * 100f).coerceIn(0f, 100f)
    }

    companion object {
        /** Points of the absolute reading between shut and floored at the least: J1979 cars span 60–90. */
        const val MIN_SPAN = 60f
        /** A «shut» reading over this is no shut throttle (a unit that started with the pedal down): capped. */
        const val MAX_SHUT = 40f
    }
}
