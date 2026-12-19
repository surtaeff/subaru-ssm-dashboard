package kg.forester.sg.data

/**
 * Values worked out from two or three sensors (the SensorBox or own CAN channels, see [SensorBox.role]) and the ECU:
 * the fuel pressure the regulator really holds, what the intercooler takes off, how hard the turbine chokes the
 * exhaust. Pure arithmetic, null whenever an input is missing or the number would mean nothing; the cards
 * ([kg.forester.sg.ui.Metrics]) and the analyzer's rules read them.
 *
 * The pressure sensors on these boxes are gauge ones (0 = atmosphere), as the ECU's boost is; an absolute one (a MAP
 * sensor, a unit marked «абс») comes to them through [SensorBox.roleBar], the atmosphere taken off.
 */
object Derived {
    /**
     * A pressure in bar, whatever unit its sensor or CAN channel was set up in (bar when the unit says nothing). An
     * «абс»/«abs» mark is left out here: [isAbsolute] tells it, [SensorBox.roleBar] takes the atmosphere off.
     */
    fun bar(v: Float, unit: String): Float = when (unit.lowercase().replace(ABS_MARK, "").trim()) {
        "кпа", "kpa" -> v / 100f
        "psi", "psia" -> v * 0.0689476f
        "мпа", "mpa" -> v * 10f
        else -> v
    }

    private val ABS_MARK = Regex("[(\\[]?(абс|abs)\\.?[)\\]]?|(?<=psi)a$")

    /** A unit that says it is absolute (over vacuum, not over the atmosphere): «бар абс», «kPa abs», «psia». */
    fun isAbsolute(unit: String): Boolean = unit.lowercase().trim().let { "абс" in it || "abs" in it || it == "psia" }

    /**
     * Fuel pressure over the manifold, bar: rail (gauge) − (MAP − atmosphere). The stock manifold-referenced (1:1)
     * regulator keeps it the same at idle and under boost (about 3 bar on these cars; a rising-rate one would raise it
     * under boost); falling under boost = the pump or filter can't keep up.
     */
    fun fuelDiffBar(fuelBar: Float?, gaugeKpa: Float?): Float? {
        if (fuelBar == null || gaugeKpa == null || fuelBar.isNaN()) return null
        return fuelBar - gaugeKpa / 100f
    }

    /** What the intercooler takes off the charge air, °C: before it − after it. */
    fun intercoolerDropC(preC: Float?, postC: Float?): Float? {
        if (preC == null || postC == null || preC.isNaN() || postC.isNaN()) return null
        return preC - postC
    }

    /**
     * Intercooler efficiency, %: the share of the heat the turbo added that it takes off again,
     * (before − after) / (before − inlet). [inletC] is the air going into the turbo: on a stock turbo Subaru the
     * ECU's intake temperature (its sensor sits in the MAF, before the turbo). Null while the turbo hardly heats the
     * air (under [MIN_RISE_C] above the inlet): the ratio of two small differences is noise.
     */
    fun intercoolerEfficiencyPct(preC: Float?, postC: Float?, inletC: Float?): Float? {
        val drop = intercoolerDropC(preC, postC) ?: return null
        if (inletC == null || inletC.isNaN()) return null
        val rise = preC!! - inletC
        if (rise < MIN_RISE_C) return null
        return (drop / rise * 100f).coerceIn(0f, 120f)
    }

    const val MIN_RISE_C = 15f

    /** Exhaust back-pressure over boost, bar: what the engine pushes against beyond what it gets in (both gauge). */
    fun exhaustOverBoostBar(exhaustBar: Float?, gaugeKpa: Float?): Float? {
        if (exhaustBar == null || gaugeKpa == null || exhaustBar.isNaN()) return null
        return exhaustBar - gaugeKpa / 100f
    }

    /**
     * Exhaust pressure to boost (both gauge, as tuners quote it): 1.5–2 is usual for a stock-sized turbo, well over 2
     * means it chokes. Null below [MIN_BOOST_BAR] of boost, where any ratio is meaningless.
     */
    fun exhaustRatio(exhaustBar: Float?, gaugeKpa: Float?): Float? {
        if (exhaustBar == null || gaugeKpa == null || exhaustBar.isNaN()) return null
        val boost = gaugeKpa / 100f
        if (boost < MIN_BOOST_BAR) return null
        return exhaustBar / boost
    }

    const val MIN_BOOST_BAR = 0.3f

    /**
     * Volumetric efficiency, %: the air the engine took per cycle against what its displacement holds at the manifold's
     * pressure and the intake temperature. On a turbo car the IAT is read before the intercooler, so it is relative.
     */
    fun vePct(mafGs: Float?, rpm: Int?, iatC: Int?, mapKpa: Float?, litres: Float?): Float? {
        if (mafGs == null || rpm == null || iatC == null || mapKpa == null || litres == null) return null
        if (mafGs.isNaN() || mapKpa.isNaN() || rpm < MIN_VE_RPM || mapKpa < MIN_VE_MAP_KPA || litres <= 0f) return null
        return mafGs * 60f / rpm * 2f * 287.05f * (iatC + 273.15f) / (mapKpa * litres * 1000f) * 100f
    }

    const val MIN_VE_RPM = 800
    const val MIN_VE_MAP_KPA = 20f
}

/**
 * [Derived.vePct] as drawn. MAF reads the air at the intake while the manifold pressure follows it only after the
 * manifold (and on a turbo the intercooler pipes) has filled or emptied, so every pedal move throws the raw ratio up or
 * down for a few samples, and on a lift-off (MAP under [Derived.MIN_VE_MAP_KPA]) or below [Derived.MIN_VE_RPM] there is
 * no number at all. Here the median of the last [WINDOW_MS] drops the lone spikes, an exponential step of [TAU_MS]
 * evens out the rest, and a gap of up to [HOLD_MS] keeps the last value instead of breaking the line.
 *
 * Only for the screen, the log keeps the raw number (as with [kg.forester.sg.ui.Smooth]). Fed once per ECU sample,
 * keyed by [kg.forester.sg.ssm.EcuSnapshot.timeMs]: every card asking for the same sample gets the same answer.
 */
class VeFilter {
    private val recent = ArrayDeque<Pair<Long, Float>>()
    private var lastT = NONE
    private var lastValidT = NONE
    private var shown: Float? = null

    @Synchronized
    fun at(timeMs: Long, raw: Float?, rpm: Int?): Float? {
        if (timeMs == lastT) return shown
        if (lastT != NONE && (timeMs < lastT - RESET_MS || timeMs > lastT + RESET_MS)) reset()
        else if (timeMs < lastT) return shown
        lastT = timeMs
        if (raw == null || raw.isNaN()) {
            if (rpm == null || rpm < STOPPED_RPM || lastValidT == NONE || timeMs - lastValidT > HOLD_MS) reset()
            return shown
        }
        recent.addLast(timeMs to raw)
        while (recent.size > 1 && timeMs - recent.first().first > WINDOW_MS) recent.removeFirst()
        val sorted = recent.map { it.second }.sorted()
        val mid = sorted.size / 2
        val med = if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
        val prev = shown
        shown = if (prev == null || lastValidT == NONE) med else {
            val a = 1f - kotlin.math.exp(-(timeMs - lastValidT).toFloat() / TAU_MS)
            prev + a * (med - prev)
        }
        lastValidT = timeMs
        return shown
    }

    private fun reset() {
        recent.clear()
        shown = null
        lastValidT = NONE
    }

    companion object {
        const val WINDOW_MS = 500L
        const val TAU_MS = 300f
        const val HOLD_MS = 2000L
        const val RESET_MS = 3000L
        const val STOPPED_RPM = 400
        private const val NONE = Long.MIN_VALUE

        /** The one the cards read. */
        val shared = VeFilter()
    }
}
