package kg.forester.sg.data

import kotlin.math.abs

/**
 * The built-in themes' pictures in the theme sheet were taken in the stock violet (tools/theme-thumbs.sh, a fresh set of
 * settings). The themes that follow the driver's hue (Графит, Неон, Светлая) show theirs: the picture's violet parts — the
 * bars, the selected item, the scene's glow — are turned to the hue, by as much as the hue is from the violet, their
 * saturation and brightness in the same proportion. What is far from the violet (the theme's own blue and teal, grey,
 * white, the warnings) stays as it was. Pure: ARGB ints in, ARGB ints out.
 */
object ThumbTint {
    /** Within this of the violet's hue a pixel turns all the way; up to twice it, less and less. */
    const val BAND_DEG = 18f

    /** Under this saturation a pixel is grey (text, lines, the ground) and is left. */
    const val MIN_SAT = 0.15f

    /** [px] (ARGB) with the parts in [from]'s hue turned to [to]'s; nothing changes when the two are one. */
    fun remap(px: IntArray, from: Int, to: Int) {
        if (from and 0xFFFFFF == to and 0xFFFFFF) return
        val f = hsv(from)
        val t = hsv(to)
        val dh = wrap(t[0] - f[0])
        val ks = if (f[1] > 0f) t[1] / f[1] else 1f
        val kv = if (f[2] > 0f) t[2] / f[2] else 1f
        val c = FloatArray(3)
        for (i in px.indices) {
            val p = px[i]
            hsv(p, c)
            if (c[1] < MIN_SAT) continue
            val d = abs(wrap(c[0] - f[0]))
            if (d >= 2 * BAND_DEG) continue
            val w = if (d <= BAND_DEG) 1f else (2 * BAND_DEG - d) / BAND_DEG
            c[0] = (c[0] + dh * w + 360f) % 360f
            c[1] = (c[1] * (1f + (ks - 1f) * w)).coerceIn(0f, 1f)
            c[2] = (c[2] * (1f + (kv - 1f) * w)).coerceIn(0f, 1f)
            px[i] = (p and 0xFF000000.toInt()) or rgb(c)
        }
    }

    /** -180..180. */
    private fun wrap(d: Float): Float = ((d % 360f) + 540f) % 360f - 180f

    fun hsv(argb: Int, out: FloatArray = FloatArray(3)): FloatArray {
        val r = (argb shr 16 and 255) / 255f
        val g = (argb shr 8 and 255) / 255f
        val b = (argb and 255) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val span = max - min
        out[0] = when {
            span == 0f -> 0f
            max == r -> 60f * (((g - b) / span) % 6f)
            max == g -> 60f * ((b - r) / span + 2f)
            else -> 60f * ((r - g) / span + 4f)
        }.let { if (it < 0f) it + 360f else it }
        out[1] = if (max == 0f) 0f else span / max
        out[2] = max
        return out
    }

    fun rgb(hsv: FloatArray): Int {
        val h = hsv[0] / 60f
        val s = hsv[1]
        val v = hsv[2]
        val i = h.toInt() % 6
        val f = h - h.toInt()
        val p = v * (1 - s)
        val q = v * (1 - s * f)
        val t = v * (1 - s * (1 - f))
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        fun ch(x: Float) = (x * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }
}
