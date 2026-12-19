package kg.forester.sg.service

/**
 * The car's fuel pressure regulator as the samples tell it: the rail (gauge, bar) against the manifold (gauge, bar).
 * A referenced one follows the manifold one to one, a fixed (returnless) one doesn't move. The caller gives steady
 * samples only (the manifold still for half a second): the box and the ECU are read apart, and at a tip-in the rail
 * sample may still be the idle one.
 *
 * The samples go into 0.1-bar bins of manifold pressure; the slope is taken over the bins' means once two bins with
 * [MIN_BIN] samples each lie [MIN_SPREAD_BAR] apart, again with every sample after. It is kept for good only once
 * the bins hold [SURE_BIN] samples each: the first version decided at the first sample past the spread, so a long idle
 * and one tip-in sample with a lagging (or pulsing) rail made a referenced regulator «fixed» for the app's life, and
 * the «low pressure» warning never came. [reset] for another car and the demo.
 *
 * FIXED is ambiguous by nature (the review): a returnless system, but also a referenced regulator with its vacuum
 * hose off. Such a rail has no «over the manifold» norm, so it gets its own: [railMedian], the median of its first
 * [NORM_SAMPLES] steady samples, the spec's (B-15) «compare against its own median ±0.5 bar». A pump at its limit,
 * a clogged filter or a hose coming off after that moves the rail off it.
 */
class FuelRegulator {
    enum class Kind { UNKNOWN, REFERENCED, FIXED }

    var kind = Kind.UNKNOWN
        private set
    private var sure = false
    private val n = IntArray(BINS)
    private val sx = DoubleArray(BINS)
    private val sy = DoubleArray(BINS)

    /** The rail's own steady samples, 0.05-bar bins (by the nearest) from 0 to 8 bar, the first [NORM_SAMPLES] of them. */
    private val railBins = IntArray(RAIL_BINS)
    private var railN = 0

    /** The median of the rail's first steady samples (gauge, bar), once [MIN_NORM] are in; null before. */
    val railMedian: Float?
        get() {
            if (railN < MIN_NORM) return null
            var c = 0
            for (i in 0 until RAIL_BINS) { c += railBins[i]; if (c * 2 >= railN) return i * RAIL_STEP }
            return null
        }

    fun feed(gaugeBar: Float, railBar: Float) {
        if (gaugeBar.isNaN() || railBar.isNaN()) return
        if (railN < NORM_SAMPLES) {
            val r = Math.round(railBar / RAIL_STEP)
            if (r in 0 until RAIL_BINS) { railBins[r]++; railN++ }
        }
        if (sure) return
        val b = Math.round((gaugeBar - LO_BAR) / STEP_BAR)
        if (b !in 0 until BINS) return
        n[b]++; sx[b] += gaugeBar.toDouble(); sy[b] += railBar.toDouble()
        kind = kindOf(slope(MIN_BIN))
        // the well-filled bins alone say the same: that stays
        if (kind != Kind.UNKNOWN && kindOf(slope(SURE_BIN)) == kind) sure = true
    }

    private fun kindOf(slope: Double?): Kind = when {
        slope == null -> Kind.UNKNOWN
        slope >= 0.6 -> Kind.REFERENCED
        slope <= 0.3 -> Kind.FIXED
        else -> Kind.UNKNOWN
    }

    /** The slope over the bins with at least [min] samples; null while they don't span [MIN_SPREAD_BAR]. */
    private fun slope(min: Int): Double? {
        var m = 0; var mx = 0.0; var my = 0.0
        var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
        for (i in 0 until BINS) if (n[i] >= min) {
            val x = sx[i] / n[i]
            m++; mx += x; my += sy[i] / n[i]
            lo = minOf(lo, x); hi = maxOf(hi, x)
        }
        if (m < 2 || hi - lo < MIN_SPREAD_BAR) return null
        mx /= m; my /= m
        var cxy = 0.0; var cxx = 0.0
        for (i in 0 until BINS) if (n[i] >= min) {
            val dx = sx[i] / n[i] - mx
            cxy += dx * (sy[i] / n[i] - my); cxx += dx * dx
        }
        return if (cxx <= 1e-9) null else cxy / cxx
    }

    fun slopeForTest(): Double? = slope(MIN_BIN)

    fun reset() {
        kind = Kind.UNKNOWN; sure = false
        n.fill(0); sx.fill(0.0); sy.fill(0.0)
        railBins.fill(0); railN = 0
    }

    companion object {
        const val MIN_BIN = 5
        const val SURE_BIN = 60
        const val MIN_SPREAD_BAR = 0.3
        /** Steady rail samples the own norm is made of, and the fewest it is told with. */
        const val NORM_SAMPLES = 300
        const val MIN_NORM = 60
        /** How far the rail may sit from its own norm on a fixed regulator, bar. */
        const val NORM_BAND_BAR = 0.5f
        private const val RAIL_STEP = 0.05f
        private const val RAIL_BINS = 160
        private const val LO_BAR = -1.0f
        private const val STEP_BAR = 0.1f
        /** −1.0 to +2.5 bar of manifold pressure. */
        private const val BINS = 36
    }
}
