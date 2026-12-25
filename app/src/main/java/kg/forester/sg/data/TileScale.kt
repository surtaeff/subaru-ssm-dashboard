package kg.forester.sg.data

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * The scale under a styled card's number (ui/TileLooks.kt): segments that light up to the value, ticks at round values,
 * the numbers that fit under them. Pure, so the arithmetic is tested; the drawing keeps to the same fractions, which is
 * what keeps the ticks on the segments' edges.
 */
object TileScale {
    /** A tick at [value], [frac] of the way along the scale; the [major] ones carry a number. */
    data class Tick(val value: Float, val frac: Float, val major: Boolean)

    /** A round step (1, 2, 2.5 or 5 times a power of ten) giving at most [maxMajors] intervals over [min]…[max]; 0 for no range. */
    fun step(min: Float, max: Float, maxMajors: Int = 5): Float {
        val range = (max - min).toDouble()
        if (!(range > 0.0) || maxMajors < 1) return 0f
        val mag = 10.0.pow(floor(log10(range / maxMajors)))
        for (m in doubleArrayOf(1.0, 2.0, 2.5, 5.0, 10.0)) {
            val s = m * mag
            if (range / s <= maxMajors + 1e-6) return s.toFloat()
        }
        return (10.0 * mag).toFloat()
    }

    /** Ticks at the multiples of [step] inside the scale, and a minor one halfway between majors. */
    fun ticks(min: Float, max: Float, maxMajors: Int = 5): List<Tick> {
        val s = step(min, max, maxMajors).toDouble()
        if (s <= 0.0) return emptyList()
        val span = (max - min).toDouble()
        val first = ceil(min / s - 1e-6).toLong()
        val last = floor(max / s + 1e-6).toLong()
        val out = ArrayList<Tick>()
        fun add(k2: Long) {
            // k2 counts half steps, so majors and minors come from one integer: no 0.30000004 drift along the scale
            val v = clean(k2 * s / 2.0)
            if (v < min - span * 1e-6 || v > max + span * 1e-6) return
            out += Tick(v.toFloat(), ((v - min) / span).toFloat().coerceIn(0f, 1f), k2 % 2L == 0L)
        }
        for (k in first - 1..last) {
            if (k >= first) add(k * 2)
            add(k * 2 + 1)
        }
        return out
    }

    /** -0.0 and float dust taken off, to a millionth of the step's size. */
    private fun clean(v: Double): Double {
        val r = (v * 1e6).roundToLong() / 1e6
        return if (r == 0.0) 0.0 else r
    }

    /** How many decimals the numbers of a scale stepped by [step] need: 0 for whole steps, 1 for 0.5, 2 for 0.25. */
    fun decimals(step: Float): Int {
        if (step <= 0f) return 0
        for (d in 0..3) {
            val scaled = step * 10.0.pow(d)
            if (abs(scaled - Math.round(scaled)) < 1e-4) return d
        }
        return 3
    }

    /**
     * A tick's number as the scale writes it: with the decimal sign of the number over it (the card formats its value
     * in the unit's language too, «14,5» on a Russian one), never «-0».
     */
    fun label(value: Float, step: Float, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val d = decimals(step)
        val s = if (d == 0) Math.round(value).toString() else String.format(locale, "%.${d}f", value)
        return if (s.startsWith("-") && s.none { it in '1'..'9' }) s.substring(1) else s
    }

    /** Segments of [pitch] (a segment and its gap) along [width], between [minN] and [maxN]. */
    fun segments(width: Float, pitch: Float, minN: Int = 8, maxN: Int = 48): Int =
        if (pitch <= 0f || width <= 0f) minN else (width / pitch).toInt().coerceIn(minN, maxN)

    /**
     * Segments for [width] near one per [pitch], picked so the numbered ticks at [majors] (fractions of the scale) fall on
     * the edges between segments as nearly as can be: the ticks are drawn on the nearest edge, so the scale reads true.
     * Of the counts within a fifth of the natural one, the one that misses the ticks least, and of those the nearest.
     */
    fun alignedSegments(width: Float, pitch: Float, majors: List<Float>, minN: Int = 8, maxN: Int = 48): Int {
        val base = segments(width, pitch, minN, maxN)
        if (majors.isEmpty()) return base
        val lo = maxOf(minN, (base * 0.8f).toInt())
        val hi = minOf(maxN, kotlin.math.ceil(base * 1.2f).toInt())
        var best = base
        var bestMiss = Float.MAX_VALUE
        for (n in lo..hi) {
            // how far each tick is from its edge, in segments
            val miss = majors.maxOf { f -> abs(f * n - Math.round(f * n)) }
            val better = miss < bestMiss - 1e-4f || (abs(miss - bestMiss) <= 1e-4f && abs(n - base) < abs(best - base))
            if (better) { best = n; bestMiss = miss }
        }
        return best
    }

    /** Lit segments of [n] for [frac] of the scale: a segment lights once the value reaches its middle; none without a value. */
    fun lit(frac: Float?, n: Int): Int {
        if (frac == null || frac.isNaN() || n <= 0) return 0
        return floor(frac.coerceIn(0f, 1f) * n + 0.5f).toInt().coerceIn(0, n)
    }

    /**
     * Where a bar grows from, as a part of the scale: zero when the scale has it (a trim of −20…+20 % lights from the
     * middle, knock of −10…0 from the right end), else the scale's start.
     */
    fun origin(min: Float, max: Float): Float =
        if (max > min && min < 0f) ((0f - min) / (max - min)).coerceIn(0f, 1f) else 0f

    /**
     * The lit part of a bar for [frac] of the scale, growing from [from] (see [origin]) to whichever side the value went,
     * as fractions; null when it stands on that zero: a pull of 0.0 lit five sixths of «Откат по детонации»'s bar.
     */
    fun litPart(frac: Float, from: Float): Pair<Float, Float>? {
        val f = if (frac.isNaN()) from else frac.coerceIn(0f, 1f)
        return if (from > 0f && abs(f - from) < 0.002f) null else minOf(f, from) to maxOf(f, from)
    }

    /**
     * Segment [i] of [n] is lit for [lit] segments counted from the start, with the bar growing from [from] segments
     * in: the ones between the two, whichever way the value went.
     */
    fun isLit(i: Int, lit: Int, from: Int): Boolean = if (lit >= from) i in from until lit else i in lit until from

    /**
     * Segment [i] of [n] lies in the warning zone: the value at its middle is over the line, above [above], below
     * [below] or further than [abs] from zero. The zone so drawn is the one the card warns by.
     */
    fun inZone(i: Int, n: Int, min: Float, max: Float, above: Float?, below: Float?, abs: Float?): Boolean {
        if (n <= 0) return false
        val v = min + (max - min) * (i + 0.5f) / n
        return (above != null && v > above) || (below != null && v < below) || (abs != null && kotlin.math.abs(v) > abs)
    }

    /**
     * Where the numbers of the scale go: for each label of [widths] centred at [centres], its left edge, kept inside
     * 0…[width] (the end ones lean inwards), or null when it would touch the one before it by less than [gap].
     */
    fun fitLabels(centres: List<Float>, widths: List<Float>, width: Float, gap: Float): List<Float?> {
        val out = ArrayList<Float?>(centres.size)
        var end = Float.NEGATIVE_INFINITY
        for (i in centres.indices) {
            val w = widths[i]
            if (w > width) { out += null; continue }
            val left = (centres[i] - w / 2f).coerceIn(0f, width - w)
            if (left < end + gap) out += null
            else { out += left; end = left + w }
        }
        return out
    }
}
