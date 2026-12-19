package kg.forester.sg.data

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * OKLCH (Björn Ottosson's OKLab in polar form): lightness [l] 0..1, chroma [c] about 0..0.37, hue [h] in degrees. The theme
 * editor moves a colour's lightness here and keeps its hue: in OKLab a lighter or darker shade looks like the same colour,
 * where in HSV a blue turns violet and a yellow turns grey. Plain maths on 0xRRGGBB ints, no Android in it.
 */
data class Oklch(val l: Double, val c: Double, val h: Double) {

    /** Back to 0xRRGGBB. Outside sRGB the chroma is taken down until it fits, so the hue and lightness stay. */
    fun toRgb(): Int {
        inGamut(l, c, h)?.let { return it }
        var lo = 0.0
        var hi = c
        repeat(22) {
            val mid = (lo + hi) / 2
            if (inGamut(l, mid, h) != null) lo = mid else hi = mid
        }
        return inGamut(l, lo, h) ?: grey(l)
    }

    companion object {
        fun of(rgb: Int): Oklch {
            val r = lin(rgb shr 16 and 255)
            val g = lin(rgb shr 8 and 255)
            val b = lin(rgb and 255)
            val lc = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
            val mc = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
            val sc = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
            val L = 0.2104542553 * lc + 0.7936177850 * mc - 0.0040720468 * sc
            val A = 1.9779984951 * lc - 2.4285922050 * mc + 0.4505937099 * sc
            val B = 0.0259040371 * lc + 0.7827717662 * mc - 0.8086757660 * sc
            val h = Math.toDegrees(atan2(B, A)).let { if (it < 0) it + 360.0 else it }
            return Oklch(L, hypot(A, B), h)
        }

        /** The colour as linear RGB, or null when a channel falls outside 0..1 by more than rounding. */
        private fun inGamut(l: Double, c: Double, h: Double): Int? {
            val hr = Math.toRadians(h)
            val a = c * cos(hr)
            val b = c * sin(hr)
            val lc = l + 0.3963377774 * a + 0.2158037573 * b
            val mc = l - 0.1055613458 * a - 0.0638541728 * b
            val sc = l - 0.0894841775 * a - 1.2914855480 * b
            val L = lc * lc * lc
            val M = mc * mc * mc
            val S = sc * sc * sc
            val r = 4.0767416621 * L - 3.3077115913 * M + 0.2309699292 * S
            val g = -1.2684380046 * L + 2.6097574011 * M - 0.3413193965 * S
            val bb = -0.0041960863 * L - 0.7034186147 * M + 1.7076147010 * S
            val eps = 1e-4
            if (r < -eps || g < -eps || bb < -eps || r > 1 + eps || g > 1 + eps || bb > 1 + eps) return null
            return (enc(r) shl 16) or (enc(g) shl 8) or enc(bb)
        }

        private fun grey(l: Double): Int = enc((l.coerceIn(0.0, 1.0)).pow(3)).let { (it shl 16) or (it shl 8) or it }

        private fun lin(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }

        private fun enc(v: Double): Int {
            val x = v.coerceIn(0.0, 1.0)
            val s = if (x <= 0.0031308) x * 12.92 else 1.055 * x.pow(1 / 2.4) - 0.055
            return (s * 255).roundToInt().coerceIn(0, 255)
        }

        /** The smaller angle between two hues, 0..180. */
        fun hueDistance(a: Double, b: Double): Double {
            val d = Math.abs(a - b) % 360.0
            return if (d > 180) 360 - d else d
        }
    }
}
