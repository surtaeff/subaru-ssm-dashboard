package kg.forester.sg.data

/**
 * A box blur over packed ARGB pixels, in place: one pass across, one down, each a running sum, so its cost doesn't grow
 * with the radius. Used once on a small copy of a background (ui/Wallpapers.kt), never per frame.
 */
object BoxBlur {
    fun blur(px: IntArray, w: Int, h: Int, r: Int) {
        if (r < 1 || w < 1 || h < 1 || px.size < w * h) return
        val tmp = IntArray(maxOf(w, h))
        for (y in 0 until h) pass(px, y * w, 1, w, r, tmp)
        for (x in 0 until w) pass(px, x, w, h, r, tmp)
    }

    /** One line of [n] pixels from [start], [step] apart: each the average of the 2r+1 round it, the ends repeated. */
    private fun pass(px: IntArray, start: Int, step: Int, n: Int, r: Int, out: IntArray) {
        var a = 0; var rr = 0; var g = 0; var b = 0
        val span = 2 * r + 1
        fun at(i: Int) = px[start + i.coerceIn(0, n - 1) * step]
        for (i in -r..r) {
            val c = at(i)
            a += c ushr 24; rr += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
        }
        for (i in 0 until n) {
            out[i] = ((a / span) shl 24) or ((rr / span) shl 16) or ((g / span) shl 8) or (b / span)
            val add = at(i + r + 1)
            val drop = at(i - r)
            a += (add ushr 24) - (drop ushr 24)
            rr += ((add shr 16) and 0xFF) - ((drop shr 16) and 0xFF)
            g += ((add shr 8) and 0xFF) - ((drop shr 8) and 0xFF)
            b += (add and 0xFF) - (drop and 0xFF)
        }
        for (i in 0 until n) px[start + i * step] = out[i]
    }
}
