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
 * [TOL_KPA] with one scale and not the other, and steady (within [STEADY_KPA] of the first for [STEADY_MS] or more),
 * settle it for the connection; until then (and for good where the two can't be told apart, a D of 26–27) 0B is read
 * the standard way, or the way a past connection of this car settled ([restore]).
 *
 * Steady (the review): right after the engine stops the manifold fills from ~30 kPa to the atmosphere in a second or
 * a few, and on its way passes the figure that, × D·10/255, is the barometer (71 for 340 kPa at 95): three polls there
 * took a standard unit for a scaled one, and its MAP read a third high for the rest of the connection.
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

    /** Whether the scale has to be told by the engine-off evidence at all (4F says other than 255 kPa). */
    val needsEvidence: Boolean = verdict == Verdict.UNKNOWN

    /** The engine-off evidence of this connection has settled [verdict] (a restored one is still checked). */
    private var settled = !needsEvidence

    /** The scale the votes in a row point to, how many, and the first of them (its reading and time). */
    private var pending: Verdict? = null
    private var votes = 0
    private var firstRaw = 0
    private var firstMs = 0L

    /** The manifold pressure of a 0B byte [raw], kPa, by the scale settled so far. */
    fun kpa(raw: Int): Float = if (verdict == Verdict.SCALED) raw * k else raw.toFloat()

    /**
     * The scale a past connection of this car settled (per VIN, see [ObdScaleMemo]): taken until this connection's own
     * engine-off evidence says otherwise, so a connection that starts with the engine running reads 0B right too.
     */
    fun restore(v: Verdict?) {
        if (!needsEvidence || settled || v == null || v == Verdict.UNKNOWN) return
        verdict = v
    }

    /**
     * One 0B reading [raw] at [nowMs] with the engine at [rpm] and the barometer (PID 33) at [baroKpa]: a vote while
     * the engine is stopped. Returns the verdict when this reading settled it, else null.
     */
    fun see(raw: Int, baroKpa: Int?, rpm: Int?, nowMs: Long): Verdict? {
        if (settled) return null
        if (rpm != 0 || baroKpa == null || baroKpa !in 50..110) { votes = 0; return null }
        val standard = abs(raw - baroKpa).toFloat()
        val scaled = abs(raw * k - baroKpa)
        val vote = when {
            scaled <= TOL_KPA && standard > TOL_KPA -> Verdict.SCALED
            standard <= TOL_KPA && scaled > TOL_KPA -> Verdict.STANDARD
            else -> { votes = 0; return null }
        }
        // a manifold still filling (or a reading that jumped) starts the count over from this one
        if (votes == 0 || vote != pending || abs(raw - firstRaw) > STEADY_KPA || nowMs < firstMs) {
            pending = vote; votes = 1; firstRaw = raw; firstMs = nowMs
            return null
        }
        votes++
        if (votes < VOTES || nowMs - firstMs < STEADY_MS) return null
        verdict = vote
        settled = true
        return verdict
    }

    companion object {
        const val TOL_KPA = 6f
        const val VOTES = 3
        /** How far the readings may stray from the first of the votes, kPa (one bit either way and a little noise). */
        const val STEADY_KPA = 2
        /** How long the votes must hold, ms: a manifold still filling moves on well within it. */
        const val STEADY_MS = 2000L

        /** PID 4F's answer data (A B C D) → its MAP maximum, kPa; null for none or 0. */
        fun maxOf4F(d: ByteArray?): Int? = d?.getOrNull(3)?.toInt()?.and(0xFF)?.takeIf { it != 0 }?.let { it * 10 }
    }
}

/**
 * The 0B scales the engine-off evidence settled, per car (its VIN, or the unit's name and calibration where it gives
 * no VIN) and 4F's MAP maximum, so the next connection reads 0B right from its start, even with the engine running.
 * A text of lines `key<TAB>maxKpa<TAB>S|X` (standard, scaled), the latest last, [KEEP] at most.
 */
object ObdScaleMemo {
    const val KEEP = 20

    /** The car's key: its VIN, else the unit's name and calibration; null where it gives neither. */
    fun key(vin: String?, ecu: String?): String? = vin?.trim()?.takeIf { it.isNotEmpty() }?.let { "vin:$it" }
        ?: ecu?.trim()?.takeIf { it.isNotEmpty() }?.let { "ecu:" + it.replace('\t', ' ').replace('\n', ' ') }

    /** The verdict kept for [key] with 4F's [maxKpa], null when none (or for another 4F: another unit). */
    fun get(text: String, key: String?, maxKpa: Int?): ObdMapScale.Verdict? {
        if (key == null || maxKpa == null) return null
        val f = lines(text).lastOrNull { it[0] == key } ?: return null
        if (f[1].toIntOrNull() != maxKpa) return null
        return when (f[2]) { "S" -> ObdMapScale.Verdict.STANDARD; "X" -> ObdMapScale.Verdict.SCALED; else -> null }
    }

    /** [text] with [key]'s verdict set to [v]. */
    fun put(text: String, key: String, maxKpa: Int, v: ObdMapScale.Verdict): String {
        val code = when (v) { ObdMapScale.Verdict.STANDARD -> "S"; ObdMapScale.Verdict.SCALED -> "X"; else -> return text }
        val rest = lines(text).filter { it[0] != key }.takeLast(KEEP - 1)
        return (rest + listOf(listOf(key, maxKpa.toString(), code))).joinToString("\n") { it.joinToString("\t") }
    }

    private fun lines(text: String): List<List<String>> = text.lines().map { it.split('\t') }.filter { it.size == 3 && it[0].isNotEmpty() }
}

/**
 * O-07: the throttle as an opening, 0 % shut to 100 % floored, out of OBD's absolute PID 11 (or the pedal's 49). J1979
 * scales the sensor's voltage, not the blade's travel: a drive-by-wire car reads about 15 % shut and 75–85 % floored,
 * so a «90 % = full throttle» never came. Shut is the least seen and floored the most seen, each over two readings
 * in a row (one bad frame moves neither); until the driver has floored it, floored is taken [MIN_SPAN] points above
 * shut (a cable car's 10–95 % passes it at once).
 *
 * A unit whose reading is about 0 shut ([MIN_SHUT]) gives the opening already: its figure stays as it is (the review:
 * with floored taken 60 points up, such a car's first 55 % in a connection read 92 %, full throttle for the fuel
 * count's enrichment and the turbo check). Obd2 takes the span only on a car by wire (it has a pedal PID): a cable
 * car's absolute reading spans more than the 60 taken, and its part throttle read full before it was ever floored.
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
        if (lo < MIN_SHUT) return v
        val shut = minOf(lo, MAX_SHUT)
        val span = maxOf(hi - shut, MIN_SPAN)
        return ((v - shut) / span * 100f).coerceIn(0f, 100f)
    }

    companion object {
        /** Points of the absolute reading between shut and floored at the least: J1979 cars span 60–90. */
        const val MIN_SPAN = 60f
        /** A «shut» reading over this is no shut throttle (a unit that started with the pedal down): capped. */
        const val MAX_SHUT = 40f
        /** A shut reading under this is the opening already (0 % shut, 100 % floored): left as it is. */
        const val MIN_SHUT = 5f
    }
}
