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

    /** The needle meter's number: the width it always has, its largest size, its baseline; it lies in the scale's opening. */
    const val NEEDLE_NUM_W = 0.62f
    const val NEEDLE_NUM = 0.36f
    const val NEEDLE_BASE = 0.64f
    /** The scale's first and last number stand here, right and left of the needle meter's own one. */
    private const val END_X = 0.467f
    /** The height of a digit against the text size. */
    const val DIGIT = 0.72f

    const val LED_NUM_W = 0.98f
    const val LED_NUM = 0.58f
    const val LED_BASE = 0.17f
    private const val LED_MOST_W = 1.12f

    /** The boxes of «LCD-табло» and «В рамке» against the text size: what they add to the digits' width, and their height. */
    const val LCD_PAD = 0.30f
    const val LCD_H = 1.30f
    const val FRAME_PAD = 0.35f
    const val FRAME_H = 1.10f

    /**
     * The needle meter's text size for a box [wide] by [high] text sizes on the number's baseline. A box less tall may be
     * wider before the needle at the ends of the scale reaches its corner, so a long number («7000», «-0.85») is larger
     * than its old share of the width gave it. [label] is half the width of the scale's end numbers, beside it.
     */
    fun needleSize(wide: Float, high: Float, label: Float): Float {
        // the needle at 135° and 45°: its middle runs along x = y, [HALF] and a little air on the inner side
        val corner = (NEEDLE_BASE - 0.05f) / (wide / 2f + high)
        val beside = maxOf(NEEDLE_NUM_W, 2f * (END_X - label - 0.02f)) / wide
        return minOf(NEEDLE_NUM, corner, beside)
    }

    /** The ring's: between the scale's numbers left and right, [label] half as wide as those. */
    fun ledSize(wide: Float, high: Float, label: Float): Float =
        minOf(LED_NUM * DIGIT / high.coerceAtLeast(DIGIT), (2f * (0.70f - label - 0.03f)).coerceIn(LED_NUM_W, LED_MOST_W) / wide)

    fun deg(v: Float, min: Float, max: Float): Float = GaugeMath.deg(GaugeMath.share(v, min, max), SWEEP)

    /** The segment [v] stands on, 0 until [SEGMENTS]; the ends of the scale are the first and the last one. */
    fun segment(v: Float, min: Float, max: Float): Int =
        Math.round(GaugeMath.share(v, min, max) * (SEGMENTS - 1)).coerceIn(0, SEGMENTS - 1)

    fun segmentDeg(i: Int): Float = GaugeMath.startDeg(SWEEP) + SWEEP * i / (SEGMENTS - 1)

    /** How far the needle at [deg] stays from the number's box, [width] wide and [height] tall; 0 = it covers it. */
    fun needleGap(deg: Float, width: Float = NEEDLE_NUM_W, height: Float = NEEDLE_NUM * DIGIT): Float {
        val a = Math.toRadians(deg.toDouble())
        val top = NEEDLE_BASE - height
        var best = Float.MAX_VALUE
        for (k in 0..200) {
            val t = -TAIL + (TIP + TAIL) * k / 200f
            val x = t * cos(a).toFloat()
            val y = t * sin(a).toFloat()
            val dx = (abs(x) - width / 2).coerceAtLeast(0f)
            val dy = maxOf(top - y, y - NEEDLE_BASE, 0f)
            best = minOf(best, hypot(dx, dy) - HALF)
        }
        return best.coerceAtLeast(0f)
    }
}
