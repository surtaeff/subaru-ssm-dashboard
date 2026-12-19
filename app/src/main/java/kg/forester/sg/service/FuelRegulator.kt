package kg.forester.sg.service

/**
 * Which fuel pressure regulator the car has, told from the data: the stock EJ one is referenced to the manifold (the
 * rail rises and falls 1:1 with the manifold pressure, about 3 bar over it), a returnless system (likely the later
 * FB/FA/EZ36, not verified per model) holds a fixed pressure over the atmosphere. On vacuum the second reads 3.5–3.7 bar
 * "over the manifold", which the rule took for a stuck regulator.
 *
 * The slope of the rail (bar, gauge) on the manifold (bar, gauge) by least squares over the warm samples: about 1 for a
 * referenced regulator, about 0 for a fixed one. Decided once the manifold has moved over [MIN_SPREAD_BAR] in at least
 * [MIN_SAMPLES] samples, and kept: a car doesn't change its regulator between two samples.
 */
class FuelRegulator {
    enum class Kind { UNKNOWN, REFERENCED, FIXED }

    var kind = Kind.UNKNOWN
        private set
    private var n = 0
    private var sx = 0.0; private var sy = 0.0; private var sxx = 0.0; private var sxy = 0.0
    private var lo = Double.MAX_VALUE; private var hi = -Double.MAX_VALUE

    /** One warm sample: the manifold [gaugeBar] and the rail [railBar], both over the atmosphere. */
    fun feed(gaugeBar: Float, railBar: Float) {
        if (kind != Kind.UNKNOWN || gaugeBar.isNaN() || railBar.isNaN()) return
        val x = gaugeBar.toDouble(); val y = railBar.toDouble()
        n++; sx += x; sy += y; sxx += x * x; sxy += x * y
        lo = minOf(lo, x); hi = maxOf(hi, x)
        if (n < MIN_SAMPLES || hi - lo < MIN_SPREAD_BAR) return
        val varX = sxx - sx * sx / n
        if (varX <= 1e-9) return
        val slope = (sxy - sx * sy / n) / varX
        kind = when {
            slope >= 0.6 -> Kind.REFERENCED
            slope <= 0.3 -> Kind.FIXED
            else -> Kind.UNKNOWN
        }
        // a slope in between (a noisy sensor, a rising-rate regulator): start over and look again
        if (kind == Kind.UNKNOWN) reset()
    }

    fun slopeForTest(): Double? = if (n < 2) null else (sxy - sx * sy / n) / (sxx - sx * sx / n)

    private fun reset() { n = 0; sx = 0.0; sy = 0.0; sxx = 0.0; sxy = 0.0; lo = Double.MAX_VALUE; hi = -Double.MAX_VALUE }

    companion object {
        const val MIN_SAMPLES = 40
        const val MIN_SPREAD_BAR = 0.3
    }
}
