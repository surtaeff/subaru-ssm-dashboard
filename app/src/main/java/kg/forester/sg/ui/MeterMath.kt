package kg.forester.sg.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The two instruments of MeterDial.kt: a needle with the number in the opening of its scale, a ring of LED segments. */
enum class Meter { NEEDLE, LED }

/** Where things are on a [Meter], in shares of its radius from the centre (y down), and the ring's segments. */
object MeterMath {
    const val SWEEP = 270f
    const val SEGMENTS = 61

    /** The needle's tip and tail, half its width at the hub. */
    const val TIP = 0.80f
    const val TAIL = 0.14f
    const val HALF = 0.024f

    /** The needle meter's number: the widest it may be, its size, its baseline; it lies in the scale's opening. */
    const val NEEDLE_NUM_W = 0.62f
    const val NEEDLE_NUM = 0.36f
    const val NEEDLE_BASE = 0.64f
    /** The height of a digit against the text size. */
    const val DIGIT = 0.72f

    const val LED_NUM_W = 0.98f
    const val LED_NUM = 0.56f
    const val LED_BASE = 0.17f

    fun deg(v: Float, min: Float, max: Float): Float = GaugeMath.deg(GaugeMath.share(v, min, max), SWEEP)

    /** The segment [v] stands on, 0 until [SEGMENTS]; the ends of the scale are the first and the last one. */
    fun segment(v: Float, min: Float, max: Float): Int =
        Math.round(GaugeMath.share(v, min, max) * (SEGMENTS - 1)).coerceIn(0, SEGMENTS - 1)

    fun segmentDeg(i: Int): Float = GaugeMath.startDeg(SWEEP) + SWEEP * i / (SEGMENTS - 1)

    /** How far the needle at [deg] stays from the number's box; 0 = it covers it. */
    fun needleGap(deg: Float): Float {
        val a = Math.toRadians(deg.toDouble())
        val top = NEEDLE_BASE - NEEDLE_NUM * DIGIT
        var best = Float.MAX_VALUE
        for (k in 0..200) {
            val t = -TAIL + (TIP + TAIL) * k / 200f
            val x = t * cos(a).toFloat()
            val y = t * sin(a).toFloat()
            val dx = (abs(x) - NEEDLE_NUM_W / 2).coerceAtLeast(0f)
            val dy = maxOf(top - y, y - NEEDLE_BASE, 0f)
            best = minOf(best, hypot(dx, dy) - HALF)
        }
        return best.coerceAtLeast(0f)
    }
}
