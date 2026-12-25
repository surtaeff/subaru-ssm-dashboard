package kg.forester.sg.service

import android.content.Context

/**
 * Tank level from the ECU's fuel sender reading (only ECUs that report it: some SH, and the USDM SG of Михаил).
 *
 * There is no reliable published table for the twin-sender saddle tank, so the mapping is learned:
 * while the car stands, the sender reading is paired with the litres known from the refills.
 * Once the pairs cover a good part of the tank, the level comes from the sender instead.
 */
/**
 * A fuel sender's reading learnt against the litres known from the refills, while the car stands (the fuel is
 * level then): 50 bins over the sender's range, a value read as litres once enough of the tank is covered.
 * [name] keeps the ECU's sender and the SensorBox's line apart; [vRange] is the top of a voltage reading.
 */
class FuelSensorCal(ctx: Context, name: String = "fuelcal", private val vRange: Double = 5.0) {
    private val p = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
    private val bins = 50
    private val sum = DoubleArray(bins)
    private val cnt = IntArray(bins)
    private var unit = p.getString("unit", "")!!
    private var smooth: Double? = null
    private var smoothMs = 0L
    private var lastLearnMs = 0L
    private var lastSaveMs = 0L
    /** Points marked by hand (see [mark]): reading, litres. They win over what the refills taught near them. */
    private var marks: List<Pair<Double, Double>> = parseMarks(p.getString("marks", "") ?: "")

    init {
        p.getString("bins", null)?.split(';')?.forEach { e ->
            val f = e.split(',')
            val i = f.getOrNull(0)?.toIntOrNull() ?: return@forEach
            if (i in 0 until bins) {
                sum[i] = f.getOrNull(1)?.toDoubleOrNull() ?: 0.0
                cnt[i] = f.getOrNull(2)?.toIntOrNull() ?: 0
            }
        }
    }

    /** Volts span 0…5, ohms 0…400 (both senders in series). */
    private fun bin(x: Double, u: String) =
        ((x / (if (u == "Ohm") 400.0 else vRange)) * bins).toInt().coerceIn(0, bins - 1)

    private fun center(i: Int, u: String) = (i + 0.5) / bins * (if (u == "Ohm") 400.0 else vRange)

    /** How far the learning has got, for the settings: points ready and the share of the tank they span. */
    fun progress(tankL: Double): Pair<Int, Double> {
        val pts = (0 until bins).filter { cnt[it] >= 6 }.map { sum[it] / cnt[it] }
        val span = if (pts.isEmpty()) 0.0 else pts.max() - pts.min()
        return pts.size to if (tankL > 0) (span / tankL).coerceIn(0.0, 1.0) else 0.0
    }

    /**
     * One sample: [v]/[ohm] from the ECU, [knownLitres] from the refills (null when unknown).
     * Returns the litres by the sender, or null while it is not learned yet.
     */
    fun process(v: Float?, ohm: Float?, knownLitres: Double?, stopped: Boolean, tankL: Double, now: Long): Double? {
        val (x, u) = when {
            ohm != null -> ohm.toDouble() to "Ohm"
            v != null -> v.toDouble() to "V"
            else -> return null
        }
        if (u != unit) { // another ECU or sender: start over
            unit = u; sum.fill(0.0); cnt.fill(0); smooth = null; marks = emptyList()
            p.edit().putString("unit", u).remove("bins").remove("marks").apply()
        }
        // the sender swings with every bump and turn: smoothed with a time constant of ~8 s (0.12 of the gap a second),
        // by time (the fast poll samples 3 times as often)
        val dt = FuelCalc.sampleDt(smoothMs, now)
        smoothMs = now
        val sm = smooth?.let { it + (x - it) * (dt * 0.12).coerceAtMost(1.0) } ?: x
        smooth = sm
        if (stopped && knownLitres != null && kotlin.math.abs(now - lastLearnMs) > 5000) {
            lastLearnMs = now
            val i = bin(sm, u)
            sum[i] += knownLitres; cnt[i]++
            if (kotlin.math.abs(now - lastSaveMs) > 60_000) save(now)
        }
        return lookup(sm, u, tankL)
    }

    private fun lookup(x: Double, u: String, tankL: Double): Double? {
        val learnt = (0 until bins).filter { cnt[it] >= 6 }.map { center(it, u) to sum[it] / cnt[it] }
        return litresAt(x, points(learnt, marks, (if (u == "Ohm") 400.0 else vRange) / bins), marks.isNotEmpty(), tankL)
    }

    /**
     * The tank holds [litres] now (the driver knows: just filled to the brim, or ran it dry): a point at the sender's
     * present reading, kept apart from the refills' learning. Null with no reading yet. A point at nearly the same
     * reading or with the same litres is replaced.
     */
    fun mark(litres: Double): Double? {
        val x = smooth ?: return null
        val step = (if (unit == "Ohm") 400.0 else vRange) / bins
        marks = (marks.filter { kotlin.math.abs(it.first - x) > step && kotlin.math.abs(it.second - litres) > 0.5 } + (x to litres)).sortedBy { it.first }
        p.edit().putString("marks", formatMarks(marks)).apply()
        return x
    }

    /** The points marked by hand, for the settings. */
    val marked: List<Pair<Double, Double>> get() = marks

    /** Forget the points marked by hand and what the refills taught: learning starts over. */
    fun reset() {
        marks = emptyList(); sum.fill(0.0); cnt.fill(0)
        p.edit().remove("marks").remove("bins").apply()
    }

    companion object {
        /** The learnt points without those a mark covers (within one bin [step] of it), and the marks, by reading. */
        fun points(learnt: List<Pair<Double, Double>>, marks: List<Pair<Double, Double>>, step: Double): List<Pair<Double, Double>> =
            (learnt.filter { l -> marks.none { kotlin.math.abs(it.first - l.first) <= step } } + marks).sortedBy { it.first }

        /**
         * Litres for the reading [x] by [pts] (reading, litres; by reading): on a straight line between two points,
         * and past the ends on with the slope of all of them (a least-squares line), within 0 and [tankL]. Until
         * 1.0-beta14 the value stopped at the last point: a tank learnt from the refills only from full down to 24 l
         * read 24 l (40 %) to the very end (Михаил, SG USDM), as the stops with the tank nearly empty are few.
         * Null while the points cover too little: three of them over [NEED_SPAN] of the tank, or two with one
         * marked by hand ([marked]).
         */
        fun litresAt(x: Double, pts: List<Pair<Double, Double>>, marked: Boolean, tankL: Double): Double? {
            val least = if (marked) 2 else 3
            if (pts.size < least) return null
            val span = pts.maxOf { it.second } - pts.minOf { it.second }
            val need = if (tankL > 0) tankL * NEED_SPAN else 20.0
            if (span < need) return null
            val l = when {
                x < pts.first().first -> pts.first().second + slope(pts) * (x - pts.first().first)
                x > pts.last().first -> pts.last().second + slope(pts) * (x - pts.last().first)
                else -> {
                    val j = pts.indexOfFirst { it.first >= x }
                    if (j == 0) pts[0].second else {
                        val (x0, y0) = pts[j - 1]
                        val (x1, y1) = pts[j]
                        if (x1 == x0) y1 else y0 + (y1 - y0) * (x - x0) / (x1 - x0)
                    }
                }
            }
            return if (tankL > 0) l.coerceIn(0.0, tankL) else l.coerceAtLeast(0.0)
        }

        /** Litres per unit of reading over all of [pts]; 0 (the end value held) when they don't rise or fall together. */
        private fun slope(pts: List<Pair<Double, Double>>): Double {
            val mx = pts.sumOf { it.first } / pts.size
            val my = pts.sumOf { it.second } / pts.size
            val sxx = pts.sumOf { (it.first - mx) * (it.first - mx) }
            if (sxx <= 0.0) return 0.0
            val k = pts.sumOf { (it.first - mx) * (it.second - my) } / sxx
            // the end segments go the other way: a sender that doesn't read the level straight, keep to the ends
            val first = pts[1].second - pts[0].second
            val last = pts[pts.size - 1].second - pts[pts.size - 2].second
            return if (first * k < 0 || last * k < 0) 0.0 else k
        }

        const val NEED_SPAN = 0.35

        fun parseMarks(s: String): List<Pair<Double, Double>> = s.split(';').mapNotNull { e ->
            val f = e.split(',').mapNotNull { it.toDoubleOrNull() }
            if (f.size == 2) f[0] to f[1] else null
        }.sortedBy { it.first }

        fun formatMarks(l: List<Pair<Double, Double>>) =
            l.joinToString(";") { "%.4f,%.2f".format(java.util.Locale.US, it.first, it.second) }
    }

    private fun save(now: Long) {
        lastSaveMs = now
        p.edit().putString("bins", (0 until bins).filter { cnt[it] > 0 }.joinToString(";") { "$it,${sum[it]},${cnt[it]}" }).apply()
    }
}
