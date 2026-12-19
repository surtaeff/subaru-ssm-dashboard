package kg.forester.sg.data

/**
 * The accent a picture suggests (BMW's «colours from your photo»): the hue most of its colourful pixels share, as one of them
 * looks on average. Grey, near-black and blown-out pixels don't vote, so a dark night photo with a few neon signs gives the
 * neon. Null when the picture has no colour to speak of. Pixels as 0xAARRGGBB or 0xRRGGBB; a few thousand are plenty.
 */
object PictureAccent {
    private const val BINS = 24

    fun of(pixels: IntArray): Int? {
        val weight = DoubleArray(BINS)
        val sumL = DoubleArray(BINS)
        val sumC = DoubleArray(BINS)
        val sumH = DoubleArray(BINS)
        for (px in pixels) {
            val o = Oklch.of(px and 0xFFFFFF)
            if (o.c < 0.06 || o.l < 0.25 || o.l > 0.95) continue
            val bin = ((o.h / 360.0) * BINS).toInt().coerceIn(0, BINS - 1)
            weight[bin] += o.c
            sumL[bin] += o.l * o.c
            sumC[bin] += o.c * o.c
            sumH[bin] += o.h * o.c
        }
        // a hue next to the bin's edge votes for its neighbour too: the strongest pair of bins wins
        var best = -1
        var bestW = 0.0
        for (i in 0 until BINS) {
            val w = weight[i] + 0.5 * (weight[(i + 1) % BINS] + weight[(i + BINS - 1) % BINS])
            if (w > bestW) { bestW = w; best = i }
        }
        val total = weight.sum()
        if (best < 0 || weight[best] <= 0.0 || total <= 0.0 || weight[best] / pixels.size < 0.002) return null
        val w = weight[best]
        // a lively shade of it: as light as an accent on a dark theme needs, its chroma kept
        return Oklch((sumL[best] / w).coerceIn(0.62, 0.8), (sumC[best] / w).coerceAtLeast(0.1), sumH[best] / w).toRgb()
    }
}
